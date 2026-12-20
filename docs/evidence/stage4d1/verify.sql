SELECT id, company, position, city, salary, source_type, source_name, verification_status, visibility, created_by, external_url, recruitment_status, created_at FROM ai_resume.job WHERE id = 18;
SELECT id, LENGTH(jd_content) AS jd_len, LEFT(jd_content, 40) AS jd_head FROM ai_resume.job WHERE id = 18;
SELECT COUNT(*) AS job_total_after FROM ai_resume.job;
SELECT COUNT(*) AS applications_after FROM ai_resume.job_application;
SELECT COUNT(*) AS rpa_tasks_after FROM ai_resume.rpa_task;
