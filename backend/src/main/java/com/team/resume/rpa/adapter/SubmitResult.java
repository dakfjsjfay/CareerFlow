package com.team.resume.rpa.adapter;

/**
 * 适配器提交结果：
 * - SUCCESS：页面出现明确的成功标识，允许任务进入 SUBMITTED
 * - UNKNOWN：无法确认结果，任务保持 WAITING_CONFIRM，由用户决定
 * - BLOCKED：出现验证码 / 风控 / 拦截提示，任务转 FAILED，绝不尝试绕过
 */
public enum SubmitResult {
    SUCCESS,
    UNKNOWN,
    BLOCKED
}
