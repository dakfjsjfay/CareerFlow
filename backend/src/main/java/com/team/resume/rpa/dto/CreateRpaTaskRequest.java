package com.team.resume.rpa.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建 RPA 投递任务请求。
 */
@Data
public class CreateRpaTaskRequest {

    @NotNull(message = "岗位不能为空")
    private Long jobId;

    @NotNull(message = "简历版本不能为空")
    private Long resumeVersionId;

    @NotBlank(message = "目标平台不能为空")
    private String targetPlatform;

    @NotBlank(message = "岗位链接不能为空")
    @Size(max = 500, message = "岗位链接过长")
    private String jobUrl;

    /** 投递话术；为空时由后端基于已确认档案事实生成 */
    @Size(max = 2000, message = "投递话术不能超过 2000 字")
    private String applyMessage;
}
