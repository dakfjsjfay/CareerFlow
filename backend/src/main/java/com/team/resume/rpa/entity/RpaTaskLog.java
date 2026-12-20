package com.team.resume.rpa.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

/**
 * RPA 任务执行日志（rpa_task_log）。
 * 只记录步骤 / 级别 / 结果 / 异常原因，严禁写入账号密码、Cookie、Token 等敏感信息。
 */
@Data
@TableName("rpa_task_log")
public class RpaTaskLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Long userId;

    private Long jobId;

    private Long resumeVersionId;

    /** 执行步骤标识，如 OPEN_PAGE/WAIT_LOGIN/FILL_FORM/UPLOAD_RESUME/SUBMIT */
    private String step;

    /** INFO/WARN/ERROR */
    private String level;

    private String message;

    private LocalDateTime createdAt;
}
