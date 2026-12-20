package com.team.resume.rpa;

/**
 * RPA 任务执行步骤标识（rpa_task.current_step / rpa_task_log.step）。
 * 暂停恢复时按 current_step 决定回到哪个执行态。
 */
public final class RpaSteps {

    public static final String CREATED = "CREATED";
    public static final String OPEN_PAGE = "OPEN_PAGE";
    public static final String WAIT_LOGIN = "WAIT_LOGIN";
    public static final String READ_JOB = "READ_JOB";
    public static final String FILL_FORM = "FILL_FORM";
    public static final String UPLOAD_RESUME = "UPLOAD_RESUME";
    public static final String WAIT_CONFIRM = "WAIT_CONFIRM";
    public static final String SUBMIT = "SUBMIT";
    public static final String DONE = "DONE";

    private RpaSteps() {
    }
}
