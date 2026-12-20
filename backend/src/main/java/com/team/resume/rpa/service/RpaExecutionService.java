package com.team.resume.rpa.service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.FilePayload;
import com.team.resume.application.dto.CreateApplicationRequest;
import com.team.resume.application.service.ApplicationService;
import com.team.resume.application.vo.ApplicationVO;
import com.team.resume.common.BusinessException;
import com.team.resume.resume.entity.Resume;
import com.team.resume.resume.entity.ResumeVersion;
import com.team.resume.resume.mapper.ResumeMapper;
import com.team.resume.resume.mapper.ResumeVersionMapper;
import com.team.resume.resume.service.ResumePdfExporter;
import com.team.resume.resume.vo.ResumeContent;
import com.team.resume.rpa.RpaSteps;
import com.team.resume.rpa.RpaTaskStatus;
import com.team.resume.rpa.adapter.RecruitPlatformAdapter;
import com.team.resume.rpa.adapter.SubmitResult;
import com.team.resume.rpa.browser.BrowserSession;
import com.team.resume.rpa.browser.BrowserSessionManager;
import com.team.resume.rpa.config.RpaExecutorConfig;
import com.team.resume.rpa.dto.ConfirmRpaTaskRequest;
import com.team.resume.rpa.entity.RpaTask;
import com.team.resume.rpa.mapper.RpaTaskMapper;
import com.team.resume.rpa.vo.RpaTaskVO;

/**
 * RPA 执行编排：启动 / 暂停 / 继续 / 取消 / 确认提交。
 * 浏览器操作全部在独立执行线程中异步推进，每一步边界都会检查暂停 / 取消信号；
 * 只有用户确认且适配器检测到明确成功标识后才写投递记录并进入 SUBMITTED。
 */
@Service
public class RpaExecutionService {

    private static final Logger log = LoggerFactory.getLogger(RpaExecutionService.class);

    /** 登录等待上限 180 秒，暂停期间不计时 */
    private static final long LOGIN_TIMEOUT_MS = 180_000;
    private static final long POLL_INTERVAL_MS = 2_000;
    /** 整条执行流程上限：登录等待 180s + 各步骤操作余量 */
    private static final long RUN_TIMEOUT_MS = 600_000;
    private static final String CONFIRM_ACTION_SUBMIT = "SUBMIT";

    /** 任务级确认锁（仅单 JVM 有效，不能替代数据库唯一约束） */
    private static final ConcurrentHashMap<Long, ReentrantLock> TASK_LOCKS = new ConcurrentHashMap<>();
    /** 用户 + 岗位级锁：串行化同一岗位的跨任务 / 跨平台确认 */
    private static final ConcurrentHashMap<String, ReentrantLock> JOB_LOCKS = new ConcurrentHashMap<>();

    private final RpaTaskService taskService;
    private final RpaTaskMapper taskMapper;
    private final RpaLogService logService;
    private final BrowserSessionManager sessionManager;
    private final ApplicationService applicationService;
    private final ResumeMapper resumeMapper;
    private final ResumeVersionMapper resumeVersionMapper;
    private final ResumePdfExporter pdfExporter;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor executor;

    public RpaExecutionService(RpaTaskService taskService,
                               RpaTaskMapper taskMapper,
                               RpaLogService logService,
                               BrowserSessionManager sessionManager,
                               ApplicationService applicationService,
                               ResumeMapper resumeMapper,
                               ResumeVersionMapper resumeVersionMapper,
                               ResumePdfExporter pdfExporter,
                               ObjectMapper objectMapper,
                               @Qualifier(RpaExecutorConfig.RPA_EXECUTOR) ThreadPoolTaskExecutor executor) {
        this.taskService = taskService;
        this.taskMapper = taskMapper;
        this.logService = logService;
        this.sessionManager = sessionManager;
        this.applicationService = applicationService;
        this.resumeMapper = resumeMapper;
        this.resumeVersionMapper = resumeVersionMapper;
        this.pdfExporter = pdfExporter;
        this.objectMapper = objectMapper;
        this.executor = executor;
    }

    /** 启动任务：仅 PENDING 可启动（PAUSED 请走 resume） */
    public RpaTaskVO start(Long userId, Long taskId) {
        RpaTask task = taskService.requireOwnedTask(userId, taskId);
        taskService.transition(task, RpaTaskStatus.STARTING, RpaSteps.OPEN_PAGE);
        try {
            executor.execute(() -> runSafely(taskId));
        } catch (TaskRejectedException e) {
            taskService.fail(task, RpaSteps.OPEN_PAGE, "执行队列已满，请稍后再试");
            throw new BusinessException(409, "执行队列已满，请稍后再试");
        }
        return taskService.detail(userId, taskId);
    }

    /** 暂停：仅执行中状态可暂停；等待确认阶段不允许暂停（可取消） */
    public RpaTaskVO pause(Long userId, Long taskId) {
        RpaTask task = taskService.requireOwnedTask(userId, taskId);
        taskService.transition(task, RpaTaskStatus.PAUSED, null);
        logService.info(task, task.getCurrentStep(), "任务已暂停，浏览器保持打开");
        return taskService.detail(userId, taskId);
    }

    /** 继续：按 current_step 恢复到对应执行态，执行线程在轮询中发现状态变化后继续 */
    public RpaTaskVO resume(Long userId, Long taskId) {
        RpaTask task = taskService.requireOwnedTask(userId, taskId);
        if (RpaTaskStatus.from(task.getStatus()) != RpaTaskStatus.PAUSED) {
            throw new BusinessException(409, "仅已暂停的任务可以继续");
        }
        if (sessionManager.get(taskId) == null) {
            throw new BusinessException(409, "浏览器会话已关闭，请取消任务后重新发起");
        }
        RpaTaskStatus target = resumeTarget(task.getCurrentStep());
        taskService.transition(task, target, null);
        logService.info(task, task.getCurrentStep(), "任务已继续");
        return taskService.detail(userId, taskId);
    }

    /** 取消：任意非终态可取消，浏览器会话立即关闭 */
    public RpaTaskVO cancel(Long userId, Long taskId) {
        RpaTask task = taskService.requireOwnedTask(userId, taskId);
        taskService.transition(task, RpaTaskStatus.CANCELLED, null);
        sessionManager.close(taskId);
        logService.info(task, task.getCurrentStep(), "任务已取消");
        return taskService.detail(userId, taskId);
    }

    /**
     * 用户确认提交：仅 WAITING_CONFIRM 状态可确认。
     *
     * 并发控制（两级业务锁，仅单 JVM 有效，不能替代数据库唯一约束）：
     * - taskId 级：同一任务同一时刻只有一个确认流程；
     * - userId + jobId 级：同一用户同一岗位跨任务 / 跨平台串行，覆盖 submit、投递记录创建与状态流转。
     * 锁内一律重新读取任务，绝不使用加锁前的旧对象。
     *
     * 结果语义：SUCCESS → 写投递记录并进入 SUBMITTED；UNKNOWN → 保持 WAITING_CONFIRM；
     * BLOCKED → FAILED（验证码 / 风控）。SUBMITTED 且已绑定记录时幂等返回成功。
     */
    public ConfirmResult confirm(Long userId, Long taskId, ConfirmRpaTaskRequest request) {
        if (request == null || !CONFIRM_ACTION_SUBMIT.equalsIgnoreCase(
                request.getAction() == null ? "" : request.getAction().trim())) {
            throw new BusinessException(400, "不支持的确认动作：" + (request == null ? null : request.getAction()));
        }
        ReentrantLock taskLock = TASK_LOCKS.computeIfAbsent(taskId, key -> new ReentrantLock());
        taskLock.lock();
        try {
            RpaTask task = taskService.requireOwnedTask(userId, taskId);
            ConfirmResult idempotent = idempotentSuccess(userId, task);
            if (idempotent != null) {
                return idempotent;
            }
            ReentrantLock jobLock = JOB_LOCKS.computeIfAbsent(
                    userId + ":" + task.getJobId(), key -> new ReentrantLock());
            jobLock.lock();
            try {
                // 拿到两级锁后重新读库，避免使用锁外的旧状态
                task = taskMapper.selectById(taskId);
                if (task == null) {
                    throw new BusinessException(404, "任务不存在");
                }
                idempotent = idempotentSuccess(userId, task);
                if (idempotent != null) {
                    return idempotent;
                }
                if (RpaTaskStatus.from(task.getStatus()) != RpaTaskStatus.WAITING_CONFIRM) {
                    throw new BusinessException(409, "任务未处于待确认状态，当前状态：" + task.getStatus());
                }
                return doConfirm(userId, task);
            } finally {
                jobLock.unlock();
            }
        } finally {
            taskLock.unlock();
        }
    }

    /** SUBMITTED 幂等：已绑定投递记录返回成功，未绑定视为数据不一致 */
    private ConfirmResult idempotentSuccess(Long userId, RpaTask task) {
        if (RpaTaskStatus.from(task.getStatus()) != RpaTaskStatus.SUBMITTED) {
            return null;
        }
        if (task.getApplicationId() == null) {
            logService.error(task, RpaSteps.DONE,
                    "任务已 SUBMITTED 但未绑定投递记录，需人工核查");
            throw new BusinessException(409, "任务已完成但未绑定投递记录，请人工核查");
        }
        return new ConfirmResult("SUCCESS", taskService.detail(userId, task.getId()));
    }

    private ConfirmResult doConfirm(Long userId, RpaTask task) {
        Long taskId = task.getId();
        BrowserSession session = sessionManager.get(taskId);
        if (session == null) {
            throw new BusinessException(409, "浏览器会话已关闭，请取消任务后重新发起");
        }
        RecruitPlatformAdapter adapter = taskService.adapterFor(task.getTargetPlatform());
        // 同一用户 + 岗位已有投递记录时不再触发页面提交，避免跨任务 / 跨平台重复投递
        if (applicationService.existsByUserAndJob(userId, task.getJobId())) {
            logService.warn(task, RpaSteps.SUBMIT, "该岗位已存在投递记录，本次确认不重复提交");
            throw new BusinessException(409, "该岗位已存在投递记录，无法重复确认投递，请人工核查");
        }
        taskService.updateStep(task, RpaSteps.SUBMIT);
        try {
            SubmitResult result = session.call("提交投递",
                    () -> adapter.submit(session.getPage()), BrowserSession.SUBMIT_TIMEOUT_MS);
            switch (result) {
                case SUCCESS -> {
                    // 投递记录创建失败（含唯一键冲突）时无法证明归属，保留现场，不进入 SUBMITTED
                    Long applicationId = createApplication(userId, task);
                    return finishSubmission(userId, task, applicationId);
                }
                case UNKNOWN -> {
                    logService.warn(task, RpaSteps.SUBMIT,
                            "未检测到明确的提交成功标识，请在浏览器中确认后重试或取消任务");
                    return new ConfirmResult("UNKNOWN", taskService.detail(userId, taskId));
                }
                default -> {
                    taskService.fail(task, RpaSteps.SUBMIT, "页面出现验证码或风控拦截，已停止自动操作");
                    sessionManager.close(taskId);
                    return new ConfirmResult("UNKNOWN", taskService.detail(userId, taskId));
                }
            }
        } catch (BusinessException e) {
            // 业务冲突（已有投递记录 / 归属不明 / 状态非法）：不标 FAILED，任务保持待确认
            throw e;
        } catch (Exception e) {
            return compensate(userId, task, null, e);
        }
    }

    /** 写入投递记录：唯一键冲突说明记录归属无法证明，直接抛业务冲突 */
    private Long createApplication(Long userId, RpaTask task) {
        CreateApplicationRequest createRequest = new CreateApplicationRequest();
        createRequest.setJobId(task.getJobId());
        createRequest.setResumeVersionId(task.getResumeVersionId());
        createRequest.setChannel(channelFor(task));
        try {
            ApplicationVO application = applicationService.create(userId, createRequest);
            return application.getId();
        } catch (BusinessException e) {
            logService.error(task, RpaSteps.SUBMIT,
                    "投递记录创建失败，未绑定任何历史记录：" + e.getMessage());
            throw e;
        }
    }

    /** 按平台映射投递渠道：本地模拟平台单独标记，BOSS 直聘记为招聘平台，未知平台不冒认招聘平台 */
    private String channelFor(RpaTask task) {
        String platform = task.getTargetPlatform();
        if ("LOCAL_MOCK".equalsIgnoreCase(platform)) {
            return ApplicationService.CHANNEL_RPA_LOCAL_MOCK;
        }
        if ("BOSS_ZHIPIN".equalsIgnoreCase(platform)) {
            return ApplicationService.CHANNEL_JOB_BOARD;
        }
        logService.warn(task, RpaSteps.SUBMIT, "未知投递平台：" + platform + "，投递渠道按手工 MANUAL 记录");
        return ApplicationService.CHANNEL_MANUAL;
    }

    /** 条件回填 application_id 并流转 SUBMITTED；绑定冲突不可补偿，流转失败走安全补偿 */
    private ConfirmResult finishSubmission(Long userId, RpaTask task, Long applicationId) {
        try {
            bindApplicationId(task, applicationId);
        } catch (BusinessException e) {
            // 任务上已绑定其它投递记录：无法用本线程记录覆盖，保留现场
            throw e;
        } catch (Exception e) {
            return compensate(userId, task, applicationId, e);
        }
        try {
            taskService.transition(task, RpaTaskStatus.SUBMITTED, RpaSteps.DONE);
        } catch (Exception e) {
            return compensate(userId, task, applicationId, e);
        }
        sessionManager.close(task.getId());
        logService.info(task, RpaSteps.DONE, "投递成功，已写入投递记录 #" + applicationId);
        return new ConfirmResult("SUCCESS", taskService.detail(userId, task.getId()));
    }

    /** 条件回填：仅在 application_id 为空时写入；已绑定其它记录时报告冲突，绝不覆盖 */
    private void bindApplicationId(RpaTask task, Long applicationId) {
        LocalDateTime now = LocalDateTime.now();
        int rows = taskMapper.update(null, Wrappers.<RpaTask>lambdaUpdate()
                .eq(RpaTask::getId, task.getId())
                .isNull(RpaTask::getApplicationId)
                .set(RpaTask::getApplicationId, applicationId)
                .set(RpaTask::getUpdatedAt, now));
        if (rows > 0) {
            task.setApplicationId(applicationId);
            task.setUpdatedAt(now);
            return;
        }
        RpaTask latest = taskMapper.selectById(task.getId());
        Long existing = latest == null ? null : latest.getApplicationId();
        if (existing == null || !existing.equals(applicationId)) {
            logService.error(task, RpaSteps.SUBMIT,
                    "application_id 回填冲突：目标 #" + applicationId + "，库中现有 " + existing);
            throw new BusinessException(409, "投递记录与任务绑定冲突，请人工核查");
        }
        task.setApplicationId(existing);
    }

    /**
     * 异常补偿：先查库现状再决策，不再无条件 fail(FAILED)。
     * - 任务已 SUBMITTED 且已绑定 → 幂等成功；
     * - 本线程已创建投递记录（归属可证）→ 尝试补齐绑定与流转，失败则保留现场并报一致性错误；
     * - 未创建投递记录且任务未终态 → 按状态机标记 FAILED。
     */
    private ConfirmResult compensate(Long userId, RpaTask task, Long applicationId, Exception cause) {
        Long taskId = task.getId();
        logService.error(task, RpaSteps.SUBMIT, "确认提交异常：" + cause.getMessage());
        sessionManager.close(taskId);
        RpaTask latest = taskMapper.selectById(taskId);
        if (latest != null && RpaTaskStatus.from(latest.getStatus()) == RpaTaskStatus.SUBMITTED
                && latest.getApplicationId() != null) {
            return new ConfirmResult("SUCCESS", taskService.detail(userId, taskId));
        }
        if (applicationId != null) {
            RpaTask fresh = latest != null ? latest : task;
            try {
                bindApplicationId(fresh, applicationId);
                taskService.transition(fresh, RpaTaskStatus.SUBMITTED, RpaSteps.DONE);
                logService.info(fresh, RpaSteps.DONE,
                        "已补齐投递记录绑定 #" + applicationId + " 并完成状态流转");
                return new ConfirmResult("SUCCESS", taskService.detail(userId, taskId));
            } catch (Exception retryError) {
                logService.error(task, RpaSteps.DONE, "投递记录 #" + applicationId
                        + " 已创建但任务状态未同步，需人工核查：" + retryError.getMessage());
                throw new BusinessException(500,
                        "投递记录已创建但任务状态未同步，请人工核查（applicationId=" + applicationId + "）");
            }
        }
        RpaTask target = latest != null ? latest : task;
        if (!RpaTaskStatus.from(target.getStatus()).isTerminal()) {
            try {
                taskService.fail(target, RpaSteps.SUBMIT, "提交过程异常：" + cause.getMessage());
            } catch (BusinessException ignored) {
                // 任务可能已被并发取消 / 终态
            }
        }
        return new ConfirmResult("UNKNOWN", taskService.detail(userId, taskId));
    }

    /** 浏览器实时读取到的岗位信息（无活动会话时为 null） */
    public Map<String, Object> currentJobInfo(Long userId, Long taskId) {
        taskService.requireOwnedTask(userId, taskId);
        BrowserSession session = sessionManager.get(taskId);
        return session != null ? session.getJobInfo() : null;
    }

    // ------------------------------------------------------------------
    // 异步执行主流程
    // ------------------------------------------------------------------

    private void runSafely(Long taskId) {
        RpaTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        try {
            run(task);
        } catch (TaskAbortedException e) {
            // 中止场景（用户取消 / 登录等待超时 / 暂停期间被取消）：任务状态已由接口或执行侧写入，
            // 这里只补日志并回收本任务的浏览器会话，绝不改写状态，也不影响其他任务的会话。
            logService.info(task, e.step, "执行已终止：" + e.getMessage());
            sessionManager.close(taskId);
        } catch (Exception e) {
            log.warn("RPA 执行异常：taskId={}，{}", taskId, e.getMessage());
            RpaTask latest = taskMapper.selectById(taskId);
            if (latest != null && !RpaTaskStatus.from(latest.getStatus()).isTerminal()) {
                try {
                    taskService.fail(latest, latest.getCurrentStep(), "执行异常：" + e.getMessage());
                } catch (BusinessException ignored) {
                    // 任务可能已被并发取消
                }
            }
            sessionManager.close(taskId);
        }
    }

    /**
     * 执行入口：整个流程（含新建页面、填写、上传、状态推进）都在会话线程内执行，
     * 保证 Playwright 对象始终由创建线程访问（见 BrowserSession 线程归属说明）。
     */
    private void run(RpaTask task) throws Exception {
        Long taskId = task.getId();
        RecruitPlatformAdapter adapter = taskService.adapterFor(task.getTargetPlatform());
        BrowserSession session = sessionManager.open(taskId);
        session.call("执行投递流程", () -> {
            doRun(task, adapter, session);
            return null;
        }, RUN_TIMEOUT_MS);
    }

    /** 以下所有 Page 操作均由 run() 通过 session.call 调度到会话线程执行 */
    private void doRun(RpaTask task, RecruitPlatformAdapter adapter, BrowserSession session) throws Exception {
        Long taskId = task.getId();
        Page page = session.getPage();

        adapter.openJobPage(page, task.getJobUrl());
        sessionManager.touch(taskId);
        logService.info(task, RpaSteps.OPEN_PAGE, "已打开岗位页面，等待登录");

        task = taskService.transition(task, RpaTaskStatus.WAITING_LOGIN, RpaSteps.WAIT_LOGIN);
        waitForLogin(task, adapter, page);
        task = reload(taskId);

        task = taskService.transition(task, RpaTaskStatus.FILLING, RpaSteps.READ_JOB);
        Map<String, Object> jobInfo = adapter.readJobInfo(page);
        session.setJobInfo(jobInfo);
        sessionManager.touch(taskId);
        logService.info(task, RpaSteps.READ_JOB, "已读取岗位信息：" + jobInfo);

        task = awaitActive(reload(taskId), RpaSteps.FILL_FORM);
        adapter.fillApplication(page, task.getApplyMessage());
        sessionManager.touch(taskId);
        task = taskService.updateStep(task, RpaSteps.FILL_FORM);
        logService.info(task, RpaSteps.FILL_FORM, "已填写投递话术（未发送）");

        task = awaitActive(reload(taskId), RpaSteps.UPLOAD_RESUME);
        FilePayload resumeFile = buildResumePayload(task);
        adapter.uploadResume(page, resumeFile);
        sessionManager.touch(taskId);
        task = taskService.updateStep(task, RpaSteps.UPLOAD_RESUME);
        logService.info(task, RpaSteps.UPLOAD_RESUME, "已上传简历文件：" + resumeFile.name);

        task = awaitActive(reload(taskId), RpaSteps.WAIT_CONFIRM);
        taskService.transition(task, RpaTaskStatus.WAITING_CONFIRM, RpaSteps.WAIT_CONFIRM);
        logService.info(task, RpaSteps.WAIT_CONFIRM, "自动填写完成，等待用户在浏览器中核对并确认提交");
        // 执行线程到此结束，浏览器保持打开，等待 confirm / cancel 接口驱动
    }

    /** 等待用户登录：暂停期间不计时，超时 180 秒任务失败 */
    private void waitForLogin(RpaTask task, RecruitPlatformAdapter adapter, Page page) throws Exception {
        long remaining = LOGIN_TIMEOUT_MS;
        while (true) {
            task = awaitActive(task, RpaSteps.WAIT_LOGIN);
            if (adapter.isLoggedIn(page)) {
                logService.info(task, RpaSteps.WAIT_LOGIN, "检测到已登录");
                return;
            }
            remaining -= POLL_INTERVAL_MS;
            if (remaining <= 0) {
                taskService.fail(task, RpaSteps.WAIT_LOGIN, "登录等待超时（3 分钟），请重新启动任务");
                throw new TaskAbortedException(RpaSteps.WAIT_LOGIN, "登录超时");
            }
            Thread.sleep(POLL_INTERVAL_MS);
        }
    }

    /**
     * 步骤边界检查：返回处于执行态的最新任务。
     * PAUSED 时挂起轮询；CANCELLED / FAILED 时抛出中止信号。
     */
    private RpaTask awaitActive(RpaTask task, String step) throws InterruptedException {
        while (true) {
            RpaTaskStatus status = RpaTaskStatus.from(task.getStatus());
            if (status == RpaTaskStatus.CANCELLED || status == RpaTaskStatus.FAILED) {
                throw new TaskAbortedException(step, "任务已进入 " + status.name());
            }
            if (status != RpaTaskStatus.PAUSED) {
                return task;
            }
            Thread.sleep(POLL_INTERVAL_MS);
            task = reload(task.getId());
        }
    }

    private RpaTask reload(Long taskId) {
        RpaTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new TaskAbortedException(RpaSteps.DONE, "任务不存在");
        }
        return task;
    }

    private static RpaTaskStatus resumeTarget(String step) {
        if (step == null) {
            throw new BusinessException(409, "当前步骤不支持恢复");
        }
        return switch (step) {
            case RpaSteps.OPEN_PAGE -> RpaTaskStatus.STARTING;
            case RpaSteps.WAIT_LOGIN -> RpaTaskStatus.WAITING_LOGIN;
            case RpaSteps.READ_JOB, RpaSteps.FILL_FORM, RpaSteps.UPLOAD_RESUME -> RpaTaskStatus.FILLING;
            default -> throw new BusinessException(409, "当前步骤不支持恢复：" + step);
        };
    }

    /** 用绑定的简历版本实时导出 PDF（内存流，不落盘） */
    private FilePayload buildResumePayload(RpaTask task) {
        ResumeVersion version = resumeVersionMapper.selectById(task.getResumeVersionId());
        Resume resume = version != null ? resumeMapper.selectById(version.getResumeId()) : null;
        if (version == null || resume == null) {
            throw new BusinessException(500, "简历版本不存在，无法生成上传文件");
        }
        ResumeContent content;
        try {
            content = objectMapper.treeToValue(version.getContent(), ResumeContent.class);
        } catch (Exception e) {
            throw new BusinessException(500, "简历内容损坏，无法生成上传文件");
        }
        byte[] pdf = pdfExporter.export(content, resume.getResumeName(), version.getVersionNumber());
        String fileName = resume.getResumeName() + "-v" + version.getVersionNumber() + ".pdf";
        return new FilePayload(fileName, "application/pdf", pdf);
    }

    /** 确认提交结果 */
    public record ConfirmResult(String result, RpaTaskVO task) {
    }

    /** 执行中止信号（取消 / 失败 / 登录超时） */
    private static final class TaskAbortedException extends RuntimeException {
        private final String step;

        private TaskAbortedException(String step, String message) {
            super(message);
            this.step = step;
        }
    }
}
