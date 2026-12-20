package com.team.resume.rpa.vo;

import java.util.Map;

import lombok.Data;

/**
 * RPA 任务详情：任务信息 + 浏览器实时读取到的岗位信息（无活动会话时为 null）。
 */
@Data
public class RpaTaskDetailVO {

    private RpaTaskVO task;

    /** 执行过程中适配器读取到的岗位页面信息 */
    private Map<String, Object> readJobInfo;
}
