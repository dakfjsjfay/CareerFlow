-- =====================================================================
-- V5_2__job_application_unique.sql
-- 目的：为 job_application 增加 UNIQUE(user_id, job_id)，为「同一岗位只投一次」
--       提供数据库级兜底，消除 ApplicationService.create() 先查后插的并发重复窗口。
--
-- 执行要求（必须遵守）：
--   1. 执行前停止应用（避免并发写入导致唯一键添加失败或产生新重复）；
--   2. 备份 job_application、application_history、rpa_task；
--   3. 执行前先人工确认第 1 段的检查结果为空；脚本发现重复会主动中止，
--      不会自动删除或合并任何历史数据。
--
-- 幂等性：索引已存在时自动跳过；重复检查每次执行都会做。
-- 回滚：ALTER TABLE job_application DROP INDEX uk_application_user_job;
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 重复数据检查（供人工先行核对，有结果时禁止继续）
-- ---------------------------------------------------------------------
SELECT user_id,
       job_id,
       COUNT(*)                    AS duplicate_count,
       GROUP_CONCAT(id ORDER BY id) AS application_ids
FROM job_application
GROUP BY user_id, job_id
HAVING COUNT(*) > 1;

-- ---------------------------------------------------------------------
-- 2. 守卫：发现重复立即中止（SQLSTATE 45000），不做任何自动删除
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS v5_2_guard_job_application_unique;

DELIMITER $$
CREATE PROCEDURE v5_2_guard_job_application_unique()
BEGIN
    DECLARE dup_groups INT DEFAULT 0;

    SELECT COUNT(*) INTO dup_groups
    FROM (
        SELECT user_id, job_id
        FROM job_application
        GROUP BY user_id, job_id
        HAVING COUNT(*) > 1
    ) duplicated;

    IF dup_groups > 0 THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'V5_2 中止：job_application 存在 (user_id, job_id) 重复数据，请先人工处理；脚本不会自动删除任何记录';
    END IF;
END$$
DELIMITER ;

CALL v5_2_guard_job_application_unique();

-- ---------------------------------------------------------------------
-- 3. 创建唯一索引（幂等：已存在则跳过）
-- ---------------------------------------------------------------------
SET @uk_exists := (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'job_application'
      AND INDEX_NAME = 'uk_application_user_job'
);

SET @ddl := IF(@uk_exists = 0,
    'ALTER TABLE job_application ADD UNIQUE KEY uk_application_user_job (user_id, job_id)',
    'SELECT ''uk_application_user_job 已存在，跳过创建'' AS note');

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------
-- 4. 清理守卫过程（保留本文件作为迁移记录，规则可追溯）
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS v5_2_guard_job_application_unique;

-- ---------------------------------------------------------------------
-- 5. 结果确认
-- ---------------------------------------------------------------------
SELECT INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'job_application'
  AND INDEX_NAME = 'uk_application_user_job'
GROUP BY INDEX_NAME, NON_UNIQUE;