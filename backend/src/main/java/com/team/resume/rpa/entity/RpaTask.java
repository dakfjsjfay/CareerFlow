package com.team.resume.rpa.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

/**
 * RPA 投递任务（rpa_task）：绑定岗位、简历版本与目标平台的一次智能投递。
 * 状态流转规则见 {@link com.team.resume.rpa.RpaTaskStatus}。
 */
@Data
@TableName("rpa_task")
public class RpaTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long jobId;

    /** 绑定的简历版本，关联 resume_version，不可覆盖 */
    private Long resumeVersionId;

    /** 目标平台，当前仅 BOSS_ZHIPIN */
    private String targetPlatform;

    /** 目标岗位页 URL（域名白名单校验后保存） */
    private String jobUrl;

    /** 用户确认后的投递话术 */
    private String applyMessage;

    /** RpaTaskStatus 枚举名 */
    private String status;

    /** 当前执行步骤标识，供暂停恢复与前端时间轴展示 */
    private String currentStep;

    private String failureReason;

    /** 投递确认成功后回填的 job_application 主键 */
    private Long applicationId;

    /** 活动任务占位 UUID，终态置 NULL（配合 uk_rpa_active 唯一索引） */
    private String activeToken;

    private LocalDateTime createdAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private LocalDateTime updatedAt;
}
