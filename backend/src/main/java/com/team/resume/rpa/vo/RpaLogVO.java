package com.team.resume.rpa.vo;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * RPA 任务执行日志视图对象。
 */
@Data
public class RpaLogVO {

    private Long id;

    private String step;

    private String level;

    private String message;

    private LocalDateTime createdAt;
}
