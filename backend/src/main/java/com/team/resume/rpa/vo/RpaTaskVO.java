package com.team.resume.rpa.vo;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * RPA 投递任务视图对象（含岗位摘要与简历版本号）。
 */
@Data
public class RpaTaskVO {

    private Long id;

    private Long jobId;

    private String jobCompany;

    private String jobPosition;

    private Long resumeVersionId;

    private Integer versionNumber;

    private String targetPlatform;

    private String jobUrl;

    private String applyMessage;

    private String status;

    private String currentStep;

    private String failureReason;

    private Long applicationId;

    private LocalDateTime createdAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private LocalDateTime updatedAt;
}
