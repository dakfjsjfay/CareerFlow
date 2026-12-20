-- =====================================================================
-- CareerFlow-AI 2.0 决赛冲刺：RPA 智能投递增量迁移
-- 适用：MySQL 8，库 ai_resume（与 init.sql / V2_0 / V3_0 / V4_0 同一库）
--
-- 执行顺序：init.sql → V2_0__base.sql → V3_0__company.sql → V3_0__company_seed.sql
--           → V4_0__job_credibility.sql → V5_0__rpa.sql
-- 说明：
--   1. 仅新增 rpa_task / rpa_task_log 两张表，不修改任何已有表结构。
--   2. 可重复执行：CREATE TABLE IF NOT EXISTS；索引先查 information_schema。
--   3. 不建物理外键，沿用「逻辑外键 + 索引」约定。
--   4. 日志表只记录步骤与结果，禁止写入账号密码、Cookie、Token 等敏感信息。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 0. 幂等辅助存储过程（与 V4_0 一致，先删后建保证最新）
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS cf_add_index;

DELIMITER $$

CREATE PROCEDURE cf_add_index(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_ddl VARCHAR(500))
BEGIN
    IF NOT EXISTS (SELECT 1
                   FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = p_table
                     AND INDEX_NAME = p_index) THEN
        SET @cf_ddl = CONCAT('ALTER TABLE `', p_table, '` ADD ', p_ddl);
        PREPARE cf_stmt FROM @cf_ddl;
        EXECUTE cf_stmt;
        DEALLOCATE PREPARE cf_stmt;
    END IF;
END$$

DELIMITER ;

-- ---------------------------------------------------------------------
-- 1. rpa_task：RPA 投递任务主表
--    状态机：PENDING → STARTING → WAITING_LOGIN → FILLING → WAITING_CONFIRM → SUBMITTED
--            中间态可 PAUSED（按 current_step 恢复）；非终态可 FAILED / CANCELLED
--    active_token：活动任务占位（创建时 UUID，进入终态置 NULL），
--    与 uk_rpa_active 唯一索引配合，保证同一用户对同岗位同平台仅一个活动任务。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS rpa_task (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id           BIGINT       NOT NULL COMMENT '归属用户，关联 sys_user',
    job_id            BIGINT       NOT NULL COMMENT '关联 job',
    resume_version_id BIGINT       NOT NULL COMMENT '绑定的简历版本，关联 resume_version，不可覆盖',
    target_platform   VARCHAR(30)  NOT NULL COMMENT '目标平台，当前仅 BOSS_ZHIPIN',
    job_url           VARCHAR(500) NOT NULL COMMENT '目标岗位页 URL（域名白名单校验后保存）',
    apply_message     TEXT         NULL COMMENT '用户确认后的投递话术',
    status            VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/STARTING/WAITING_LOGIN/FILLING/WAITING_CONFIRM/PAUSED/SUBMITTED/FAILED/CANCELLED',
    current_step      VARCHAR(50)  NULL COMMENT '当前执行步骤标识，供暂停恢复与前端时间轴展示',
    failure_reason    VARCHAR(500) NULL COMMENT '失败原因（终态 FAILED 时填写）',
    application_id    BIGINT       NULL COMMENT '投递确认成功后回填的 job_application 主键',
    active_token      VARCHAR(36)  NULL COMMENT '活动任务占位 UUID，终态置 NULL（配合唯一索引）',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    started_at        DATETIME     NULL COMMENT '首次启动时间',
    finished_at       DATETIME     NULL COMMENT '终态完成时间',
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RPA 智能投递任务';

-- 同用户同岗位同平台仅允许一个活动任务（active_token 为 NULL 时 MySQL 唯一索引不冲突）
CALL cf_add_index('rpa_task', 'uk_rpa_active',
    'UNIQUE KEY uk_rpa_active (user_id, job_id, target_platform, active_token)');
-- 用户任务列表分页查询
CALL cf_add_index('rpa_task', 'idx_rpa_user',
    'KEY idx_rpa_user (user_id, id)');

-- ---------------------------------------------------------------------
-- 2. rpa_task_log：任务执行日志
--    只记录步骤 / 级别 / 结果 / 异常原因；严禁写入敏感认证信息。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS rpa_task_log (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    task_id           BIGINT       NOT NULL COMMENT '关联 rpa_task',
    user_id           BIGINT       NOT NULL COMMENT '归属用户（冗余，便于归属校验与排查）',
    job_id            BIGINT       NOT NULL COMMENT '关联 job（冗余）',
    resume_version_id BIGINT       NOT NULL COMMENT '绑定的简历版本（冗余）',
    step              VARCHAR(50)  NOT NULL COMMENT '执行步骤标识，如 OPEN_PAGE/WAIT_LOGIN/FILL_FORM/UPLOAD_RESUME/SUBMIT',
    level             VARCHAR(10)  NOT NULL DEFAULT 'INFO' COMMENT 'INFO/WARN/ERROR',
    message           VARCHAR(1024) NOT NULL COMMENT '执行结果或异常原因（不含敏感信息）',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '记录时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RPA 投递任务执行日志';

-- 任务日志增量拉取（前端 afterId 轮询）
CALL cf_add_index('rpa_task_log', 'idx_rpa_log_task',
    'KEY idx_rpa_log_task (task_id, id)');

DROP PROCEDURE IF EXISTS cf_add_index;
