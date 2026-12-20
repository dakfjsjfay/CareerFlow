package com.team.resume.rpa.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.team.resume.application.entity.JobApplication;
import com.team.resume.application.mapper.JobApplicationMapper;
import com.team.resume.common.BusinessException;
import com.team.resume.common.PageResult;
import com.team.resume.job.entity.Job;
import com.team.resume.job.mapper.JobMapper;
import com.team.resume.resume.entity.Resume;
import com.team.resume.resume.entity.ResumeVersion;
import com.team.resume.resume.mapper.ResumeMapper;
import com.team.resume.resume.mapper.ResumeVersionMapper;
import com.team.resume.rpa.RpaSteps;
import com.team.resume.rpa.RpaTaskStatus;
import com.team.resume.rpa.adapter.RecruitPlatformAdapter;
import com.team.resume.rpa.dto.CreateRpaTaskRequest;
import com.team.resume.rpa.entity.RpaTask;
import com.team.resume.rpa.mapper.RpaTaskMapper;
import com.team.resume.rpa.vo.RpaTaskVO;

/**
 * RPA 投递任务：创建校验、查询、状态机流转。
 * 状态只能由后端变更（docs/api.md §17）；归属校验失败一律 404，不暴露他人任务存在性。
 */
@Service
public class RpaTaskService {

    /**
     * 活动任务占位值：同一用户 + 岗位 + 平台最多一条非终态任务，由唯一索引
     * uk_rpa_active(user_id, job_id, target_platform, active_token) 兜底；
     * 终态置 NULL（MySQL 唯一索引允许多个 NULL），历史任务不影响新任务创建。
     */
    public static final String ACTIVE_TOKEN = "ACTIVE";

    private final RpaTaskMapper taskMapper;
    private final JobMapper jobMapper;
    private final ResumeMapper resumeMapper;
    private final ResumeVersionMapper resumeVersionMapper;
    private final JobApplicationMapper applicationMapper;
    private final RpaLogService logService;
    private final RpaMessageService messageService;
    private final Map<String, RecruitPlatformAdapter> adapters;

    public RpaTaskService(RpaTaskMapper taskMapper,
                          JobMapper jobMapper,
                          ResumeMapper resumeMapper,
                          ResumeVersionMapper resumeVersionMapper,
                          JobApplicationMapper applicationMapper,
                          RpaLogService logService,
                          RpaMessageService messageService,
                          List<RecruitPlatformAdapter> adapterList) {
        this.taskMapper = taskMapper;
        this.jobMapper = jobMapper;
        this.resumeMapper = resumeMapper;
        this.resumeVersionMapper = resumeVersionMapper;
        this.applicationMapper = applicationMapper;
        this.logService = logService;
        this.messageService = messageService;
        this.adapters = adapterList.stream()
                .collect(Collectors.toMap(RecruitPlatformAdapter::platform, Function.identity()));
    }

    public RpaTaskVO create(Long userId, CreateRpaTaskRequest request) {
        RecruitPlatformAdapter adapter = adapterFor(request.getTargetPlatform());
        String jobUrl = request.getJobUrl().trim();
        if (!adapter.urlAllowed(jobUrl)) {
            throw new BusinessException(400, "岗位链接不属于目标平台 " + adapter.platform() + "，请检查后重试");
        }

        Job job = requireJob(request.getJobId());
        ResumeVersion version = requireOwnedVersion(userId, request.getResumeVersionId());

        boolean alreadyApplied = applicationMapper.selectCount(new LambdaQueryWrapper<JobApplication>()
                .eq(JobApplication::getUserId, userId)
                .eq(JobApplication::getJobId, job.getId())) > 0;
        if (alreadyApplied) {
            throw new BusinessException(409, "该岗位已投递，请勿重复投递");
        }

        RpaTask task = new RpaTask();
        task.setUserId(userId);
        task.setJobId(job.getId());
        task.setResumeVersionId(version.getId());
        task.setTargetPlatform(adapter.platform());
        task.setJobUrl(jobUrl);
        String applyMessage = request.getApplyMessage();
        if (applyMessage == null || applyMessage.isBlank()) {
            applyMessage = messageService.generate(userId, job.getId(), version.getId());
        }
        task.setApplyMessage(applyMessage.trim());
        task.setStatus(RpaTaskStatus.PENDING.name());
        task.setCurrentStep(RpaSteps.CREATED);
        task.setActiveToken(ACTIVE_TOKEN);
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        try {
            taskMapper.insert(task);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(409, "该岗位已有进行中的智能投递任务，请先完成或取消");
        }
        logService.info(task, RpaSteps.CREATED, "任务创建成功，平台 " + adapter.platform());
        return toVO(task, job, version);
    }

    public PageResult<RpaTaskVO> list(Long userId, long page, long size, String status) {
        long safePage = Math.max(page, 1);
        long safeSize = Math.min(Math.max(size, 1), 50);

        LambdaQueryWrapper<RpaTask> wrapper = new LambdaQueryWrapper<RpaTask>()
                .eq(RpaTask::getUserId, userId)
                .orderByDesc(RpaTask::getUpdatedAt)
                .orderByDesc(RpaTask::getId);
        if (status != null && !status.isBlank()) {
            wrapper.eq(RpaTask::getStatus, RpaTaskStatus.from(status).name());
        }

        Page<RpaTask> result = taskMapper.selectPage(new Page<>(safePage, safeSize), wrapper);
        List<RpaTaskVO> items = toVOs(result.getRecords());
        return new PageResult<>(items, result.getTotal(), safePage, safeSize);
    }

    public RpaTaskVO detail(Long userId, Long taskId) {
        RpaTask task = requireOwnedTask(userId, taskId);
        return toVOs(List.of(task)).get(0);
    }

    /** 重新生成 AI 投递话术：仅任务未启动（PENDING）或已暂停（PAUSED）时允许 */
    public RpaTaskVO regenerateMessage(Long userId, Long taskId) {
        RpaTask task = requireOwnedTask(userId, taskId);
        RpaTaskStatus status = RpaTaskStatus.from(task.getStatus());
        if (status != RpaTaskStatus.PENDING && status != RpaTaskStatus.PAUSED) {
            throw new BusinessException(409, "当前状态不允许重新生成话术，请先暂停或等待任务结束");
        }
        task.setApplyMessage(messageService.generate(userId, task.getJobId(), task.getResumeVersionId()));
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);
        logService.info(task, task.getCurrentStep(), "已重新生成投递话术");
        return toVOs(List.of(task)).get(0);
    }

    public RpaTask requireOwnedTask(Long userId, Long taskId) {
        RpaTask task = taskMapper.selectById(taskId);
        if (task == null || !task.getUserId().equals(userId)) {
            throw new BusinessException(404, "投递任务不存在");
        }
        return task;
    }

    public RecruitPlatformAdapter adapterFor(String platform) {
        if (platform == null || platform.isBlank()) {
            throw new BusinessException(400, "目标平台不能为空");
        }
        RecruitPlatformAdapter adapter = adapters.get(platform.trim().toUpperCase());
        if (adapter == null) {
            throw new BusinessException(400, "暂不支持的平台：" + platform
                    + "，当前支持：" + String.join(" / ", adapters.keySet()));
        }
        return adapter;
    }

    /**
     * 状态机流转（仅后端调用）：非法流转 409；终态自动写 finished_at 并释放 active_token。
     */
    public RpaTask transition(RpaTask task, RpaTaskStatus target, String step) {
        RpaTaskStatus current = RpaTaskStatus.from(task.getStatus());
        if (!current.canTransitionTo(target)) {
            throw new BusinessException(409,
                    "不允许从 " + current.name() + " 流转到 " + target.name()
                            + "，可选状态：" + String.join(" / ", current.allowedTargets()));
        }
        LocalDateTime now = LocalDateTime.now();
        task.setStatus(target.name());
        if (step != null) {
            task.setCurrentStep(step);
        }
        if (target == RpaTaskStatus.STARTING && task.getStartedAt() == null) {
            task.setStartedAt(now);
        }
        task.setUpdatedAt(now);
        if (target.isTerminal()) {
            // 终态更新与 active_token 释放合并为同一条 UPDATE：
            // 1) updateById 会忽略 null 字段，active_token 必须显式 set(NULL) 才能真正释放占位；
            // 2) 单条语句避免「状态已终态、token 未释放」的中间态永久占用 uk_rpa_active。
            task.setFinishedAt(now);
            task.setActiveToken(null);
            LambdaUpdateWrapper<RpaTask> update = Wrappers.<RpaTask>lambdaUpdate()
                    .eq(RpaTask::getId, task.getId())
                    .set(RpaTask::getStatus, task.getStatus())
                    .set(RpaTask::getUpdatedAt, now)
                    .set(RpaTask::getFinishedAt, now)
                    .set(RpaTask::getActiveToken, null);
            if (task.getCurrentStep() != null) {
                update.set(RpaTask::getCurrentStep, task.getCurrentStep());
            }
            if (task.getStartedAt() != null) {
                update.set(RpaTask::getStartedAt, task.getStartedAt());
            }
            if (task.getFailureReason() != null) {
                update.set(RpaTask::getFailureReason, task.getFailureReason());
            }
            taskMapper.update(null, update);
        } else {
            taskMapper.updateById(task);
        }
        logService.info(task, task.getCurrentStep(), "状态：" + current.name() + " → " + target.name());
        return task;
    }

    /** 仅更新当前步骤（不变更状态），供执行线程在各步骤间推进 */
    public RpaTask updateStep(RpaTask task, String step) {
        task.setCurrentStep(step);
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);
        return task;
    }

    /** 标记失败：写 failure_reason 并进入终态 FAILED */
    public RpaTask fail(RpaTask task, String step, String reason) {
        task.setFailureReason(reason);
        RpaTask updated = transition(task, RpaTaskStatus.FAILED, step);
        logService.error(updated, step, "任务失败：" + reason);
        return updated;
    }

    private Job requireJob(Long jobId) {
        Job job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new BusinessException(404, "岗位不存在");
        }
        return job;
    }

    private ResumeVersion requireOwnedVersion(Long userId, Long versionId) {
        ResumeVersion version = resumeVersionMapper.selectById(versionId);
        if (version == null) {
            throw new BusinessException(404, "简历版本不存在");
        }
        Resume resume = resumeMapper.selectById(version.getResumeId());
        if (resume == null || !resume.getUserId().equals(userId)) {
            throw new BusinessException(404, "简历版本不存在");
        }
        return version;
    }

    private List<RpaTaskVO> toVOs(List<RpaTask> tasks) {
        if (tasks.isEmpty()) {
            return List.of();
        }
        Map<Long, Job> jobs = jobMapper.selectBatchIds(
                        tasks.stream().map(RpaTask::getJobId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(Job::getId, Function.identity()));
        Map<Long, ResumeVersion> versions = resumeVersionMapper.selectBatchIds(
                        tasks.stream().map(RpaTask::getResumeVersionId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(ResumeVersion::getId, Function.identity()));
        return tasks.stream()
                .map(task -> toVO(task, jobs.get(task.getJobId()), versions.get(task.getResumeVersionId())))
                .toList();
    }

    private RpaTaskVO toVO(RpaTask task, Job job, ResumeVersion version) {
        RpaTaskVO vo = new RpaTaskVO();
        vo.setId(task.getId());
        vo.setJobId(task.getJobId());
        vo.setJobCompany(job != null ? job.getCompany() : null);
        vo.setJobPosition(job != null ? job.getPosition() : null);
        vo.setResumeVersionId(task.getResumeVersionId());
        vo.setVersionNumber(version != null ? version.getVersionNumber() : null);
        vo.setTargetPlatform(task.getTargetPlatform());
        vo.setJobUrl(task.getJobUrl());
        vo.setApplyMessage(task.getApplyMessage());
        vo.setStatus(task.getStatus());
        vo.setCurrentStep(task.getCurrentStep());
        vo.setFailureReason(task.getFailureReason());
        vo.setApplicationId(task.getApplicationId());
        vo.setCreatedAt(task.getCreatedAt());
        vo.setStartedAt(task.getStartedAt());
        vo.setFinishedAt(task.getFinishedAt());
        vo.setUpdatedAt(task.getUpdatedAt());
        return vo;
    }
}
