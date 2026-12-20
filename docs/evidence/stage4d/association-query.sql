SELECT
    r.id AS rpa_task_id, r.user_id, r.job_id, r.resume_version_id,
    r.status AS rpa_status, r.application_id, r.active_token, r.current_step,
    a.status AS application_status, a.applied_at,
    l.id AS log_id, l.step, l.level, l.message
FROM rpa_task r
LEFT JOIN job_application a ON r.application_id = a.id
LEFT JOIN rpa_task_log l ON r.id = l.task_id
WHERE r.id = 16
ORDER BY l.id;
