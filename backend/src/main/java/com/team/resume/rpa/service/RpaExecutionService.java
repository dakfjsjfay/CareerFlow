package com.team.resume.rpa.service;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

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
     * SUCCESS → 写投递记录（复用 ApplicationService）并进入 SUBMITTED；
     * UNKNOWN → 保持 WAITING_CONFIRM，由用户在浏览器中自行确认；
     * BLOCKED → 进入 FAILED，绝不绕过验证码 / 风控。
     */
    public ConfirmResult confirm(Long userId, Long taskId, ConfirmRpaTaskRequest request) {
        if (request == null || !CONFIRM_ACTION_SUBMIT.equalsIgnoreCase(
                request.getAction() == null ? "" : request.getAction().trim())) {
            throw new BusinessException(400, "不支持的确认动作：" + (request == null ? null : request.getAction()));
        }
        RpaTask task = taskService.requireOwnedTask(userId, taskId);
        if (RpaTaskStatus.from(task.getStatus()) != RpaTaskStatus.WAITING_CONFIRM) {
            throw new BusinessException(409, "任务未处于待确认状态，当前状态：" + task.getStatus());
        }
        BrowserSession session = sessionManager.get(taskId);
        if (session == null) {
            throw new BusinessException(409, "浏览器会话已关闭，请取消任务后重新发起");
        }
        RecruitPlatformAdapter adapter = taskService.adapterFor(task.getTargetPlatform());
        taskService.updateStep(task, RpaSteps.SUBMIT);
        try {
            SubmitResult result = session.call("提交投递",
                    () -> adapter.submit(session.getPage()), BrowserSession.SUBMIT_TIMEOUT_MS);
            switch (result) {
                case SUCCESS -> {
                    CreateApplicationRequest createRequest = new CreateApplicationRequest();
                    createRequest.setJobId(task.getJobId());
                    createRequest.setResumeVersionId(task.getResumeVersionId());
                    ApplicationVO application = applicationService.create(userId, createRequest);
                    task.setApplicationId(application.getId());
                    taskMapper.updateById(task);
                    taskService.transition(task, RpaTaskStatus.SUBMITTED, RpaSteps.DONE);
                    sessionManager.close(taskId);
                    logService.info(task, RpaSteps.DONE, "投递成功，已写入投递记录 #" + application.getId());
                    return new ConfirmResult("SUCCESS", taskService.detail(userId, taskId));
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
            throw e;
        } catch (Exception e) {
            log.warn("RPA 提交异常：taskId={}，{}", taskId, e.getMessage());
            taskService.fail(task, RpaSteps.SUBMIT, "提交过程异常：" + e.getMessage());
            sessionManager.close(taskId);
            return new ConfirmResult("UNKNOWN", taskService.detail(userId, taskId));
        }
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
            // 暂停期间被取消 / 失败：状态已由接口侧写入，仅补日志
            logService.info(task, e.step, "执行已终止：" + e.getMessage());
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
