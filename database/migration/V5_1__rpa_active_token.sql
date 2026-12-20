-- =====================================================================
-- V5_1__rpa_active_token.sql
-- 执行要求：执行前必须停止应用（避免执行中的任务被并发修改），并备份 rpa_task / rpa_task_log。
-- 目的：把「活动任务占位」从随机 UUID 改为固定值 ACTIVE，
--       使唯一索引 uk_rpa_active(user_id, job_id, target_platform, active_token)
--       真正约束「同一用户 + 同一岗位 + 同一平台最多一条非终态任务」。
-- 规范：本项目未使用 Flyway/Liquibase，database/migration 下脚本按
--       V{major}_{minor}__{name}.sql 命名，由 mysql 客户端手工执行（幂等可重跑）。
-- 约束：
--   1) 只做数据迁移：不改表结构、不改索引、不物理删除任何历史行；
--   2) 幂等：可重复执行，第二次影响 0 行，且不产生重复审计日志；
--   3) 执行顺序：审计 → 取消重复活动任务 → 释放终态 token → 写 ACTIVE 占位，
--      每步都保证不会触发唯一索引冲突；
--   4) 重复活动任务规则：同组保留 id 最小（最早创建）的一条，其余置为 CANCELLED，
--      写入 failure_reason 与 rpa_task_log（step=MIGRATION_ACTIVE_TOKEN）；
--   5) 已处于 SUBMITTED / FAILED / CANCELLED 的历史记录只做 token 释放，不改状态。
-- =====================================================================

-- 1. 审计：记录即将被取消的重复活动任务（幂等：同一任务只写一条审计）
INSERT INTO rpa_task_log (task_id, user_id, job_id, resume_version_id, step, level, message, created_at)
SELECT t.id, t.user_id, t.job_id, t.resume_version_id, 'MIGRATION_ACTIVE_TOKEN', 'WARN',
       CONCAT('迁移V5_1：同岗位存在重复活动任务，保留任务#', d.keep_id,
              '，本任务自动取消，迁移前 active_token=', t.active_token),
       NOW()
FROM rpa_task t
JOIN (
    SELECT user_id, job_id, target_platform, MIN(id) AS keep_id
    FROM rpa_task
    WHERE active_token IS NOT NULL
      AND status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
    GROUP BY user_id, job_id, target_platform
    HAVING COUNT(*) > 1
) d ON d.user_id = t.user_id AND d.job_id = t.job_id AND d.target_platform = t.target_platform
WHERE t.active_token IS NOT NULL
  AND t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.id <> d.keep_id
  AND NOT EXISTS (
      SELECT 1
      FROM (SELECT task_id FROM rpa_task_log WHERE step = 'MIGRATION_ACTIVE_TOKEN') audited
      WHERE audited.task_id = t.id
  );

-- 2. 取消重复的活动任务（保留最早一条）：先释放 token 再改状态，避免唯一索引冲突
UPDATE rpa_task t
JOIN (
    SELECT user_id, job_id, target_platform, MIN(id) AS keep_id
    FROM rpa_task
    WHERE active_token IS NOT NULL
      AND status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
    GROUP BY user_id, job_id, target_platform
    HAVING COUNT(*) > 1
) d ON d.user_id = t.user_id AND d.job_id = t.job_id AND d.target_platform = t.target_platform
SET t.active_token = NULL,
    t.status = 'CANCELLED',
    t.failure_reason = CONCAT('迁移V5_1：同岗位重复活动任务，已自动取消，保留任务#', d.keep_id),
    t.finished_at = COALESCE(t.finished_at, NOW()),
    t.updated_at = NOW()
WHERE t.active_token IS NOT NULL
  AND t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.id <> d.keep_id;

-- 3. 终态任务释放占位：历史遗留的非空 token 统一置 NULL（唯一索引允许多个 NULL）
UPDATE rpa_task
SET active_token = NULL
WHERE active_token IS NOT NULL
  AND status IN ('SUBMITTED', 'FAILED', 'CANCELLED');

-- 4. 剩余非终态任务统一写固定占位 ACTIVE
UPDATE rpa_task
SET active_token = 'ACTIVE'
WHERE active_token IS NOT NULL
  AND active_token <> 'ACTIVE'
  AND status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED');

-- =====================================================================
-- 5. 归一化「非终态 + NULL token」脏数据（阶段四补强）
--    该状态不会由应用产生（create 必写 ACTIVE，终态必置 NULL），
--    但人工 SQL / 历史脚本可能留下：它不受 uk_rpa_active 约束，会导致同组多个活动任务。
--    规则：
--      5.1/5.2 同组已有 ACTIVE：保留 ACTIVE，其余非终态 NULL 任务取消并审计；
--      5.3/5.4/5.5 同组没有 ACTIVE：保留一条（优先 started_at 非空，其次 id 最小）
--                 提升为 ACTIVE，其余取消并审计；终态历史记录不参与、不修改。
--    幂等：执行后每组只剩一条 ACTIVE，无「非终态 + NULL」，重跑全部 0 行。
-- =====================================================================

-- 5.1 审计：同组已有 ACTIVE 时将被取消的非终态 NULL 任务
INSERT INTO rpa_task_log (task_id, user_id, job_id, resume_version_id, step, level, message, created_at)
SELECT t.id, t.user_id, t.job_id, t.resume_version_id, 'MIGRATION_ACTIVE_TOKEN', 'WARN',
       CONCAT('迁移V5_1：同组已有活动任务#', d.keep_id,
              '，本任务为非终态但无活动占位（active_token=NULL），自动取消'),
       NOW()
FROM rpa_task t
JOIN (
    SELECT user_id, job_id, target_platform,
           MIN(CASE WHEN active_token = 'ACTIVE' THEN id END) AS keep_id
    FROM rpa_task
    WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
    GROUP BY user_id, job_id, target_platform
    HAVING SUM(active_token = 'ACTIVE') > 0
) d ON d.user_id = t.user_id AND d.job_id = t.job_id AND d.target_platform = t.target_platform
WHERE t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.active_token IS NULL
  AND t.id <> d.keep_id
  AND NOT EXISTS (
      SELECT 1 FROM (SELECT task_id FROM rpa_task_log WHERE step = 'MIGRATION_ACTIVE_TOKEN') audited
      WHERE audited.task_id = t.id
  );

-- 5.2 取消同组多余的非终态 NULL 任务（保留 ACTIVE 那条）
UPDATE rpa_task t
JOIN (
    SELECT user_id, job_id, target_platform,
           MIN(CASE WHEN active_token = 'ACTIVE' THEN id END) AS keep_id
    FROM rpa_task
    WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
    GROUP BY user_id, job_id, target_platform
    HAVING SUM(active_token = 'ACTIVE') > 0
) d ON d.user_id = t.user_id AND d.job_id = t.job_id AND d.target_platform = t.target_platform
SET t.active_token = NULL,
    t.status = 'CANCELLED',
    t.failure_reason = CONCAT('迁移V5_1：同组已有活动任务#', d.keep_id, '，本任务（非终态但无活动占位）自动取消'),
    t.finished_at = COALESCE(t.finished_at, NOW()),
    t.updated_at = NOW()
WHERE t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.active_token IS NULL
  AND t.id <> d.keep_id;

-- 5.3 审计：同组没有 ACTIVE 时，将被取消的多余非终态 NULL 任务
INSERT INTO rpa_task_log (task_id, user_id, job_id, resume_version_id, step, level, message, created_at)
SELECT t.id, t.user_id, t.job_id, t.resume_version_id, 'MIGRATION_ACTIVE_TOKEN', 'WARN',
       CONCAT('迁移V5_1：同组无活动占位，保留任务#', d.keep_id,
              '（优先已启动任务），本任务自动取消（active_token=NULL）'),
       NOW()
FROM rpa_task t
JOIN (
    SELECT k.user_id, k.job_id, k.target_platform, k.keep_id
    FROM (
        SELECT id AS keep_id, user_id, job_id, target_platform,
               ROW_NUMBER() OVER (PARTITION BY user_id, job_id, target_platform
                                  ORDER BY (started_at IS NULL), id) AS rn
        FROM rpa_task
        WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
          AND active_token IS NULL
    ) k
    JOIN (
        SELECT user_id, job_id, target_platform
        FROM rpa_task
        WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
        GROUP BY user_id, job_id, target_platform
        HAVING COALESCE(SUM(active_token = 'ACTIVE'), 0) = 0
    ) g ON g.user_id = k.user_id AND g.job_id = k.job_id AND g.target_platform = k.target_platform
    WHERE k.rn = 1
) d ON d.user_id = t.user_id AND d.job_id = t.job_id AND d.target_platform = t.target_platform
WHERE t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.active_token IS NULL
  AND t.id <> d.keep_id
  AND NOT EXISTS (
      SELECT 1 FROM (SELECT task_id FROM rpa_task_log WHERE step = 'MIGRATION_ACTIVE_TOKEN') audited
      WHERE audited.task_id = t.id
  );

-- 5.4 取消同组多余的非终态 NULL 任务（保留 keep_id）
UPDATE rpa_task t
JOIN (
    SELECT k.user_id, k.job_id, k.target_platform, k.keep_id
    FROM (
        SELECT id AS keep_id, user_id, job_id, target_platform,
               ROW_NUMBER() OVER (PARTITION BY user_id, job_id, target_platform
                                  ORDER BY (started_at IS NULL), id) AS rn
        FROM rpa_task
        WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
          AND active_token IS NULL
    ) k
    JOIN (
        SELECT user_id, job_id, target_platform
        FROM rpa_task
        WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
        GROUP BY user_id, job_id, target_platform
        HAVING COALESCE(SUM(active_token = 'ACTIVE'), 0) = 0
    ) g ON g.user_id = k.user_id AND g.job_id = k.job_id AND g.target_platform = k.target_platform
    WHERE k.rn = 1
) d ON d.user_id = t.user_id AND d.job_id = t.job_id AND d.target_platform = t.target_platform
SET t.active_token = NULL,
    t.status = 'CANCELLED',
    t.failure_reason = CONCAT('迁移V5_1：同组无活动占位，保留任务#', d.keep_id, '，本任务自动取消'),
    t.finished_at = COALESCE(t.finished_at, NOW()),
    t.updated_at = NOW()
WHERE t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.active_token IS NULL
  AND t.id <> d.keep_id;

-- 5.5 将保留任务提升为 ACTIVE（包括「只有一条非终态 NULL」的孤立脏数据）
UPDATE rpa_task t
JOIN (
    SELECT k.user_id, k.job_id, k.target_platform, k.keep_id
    FROM (
        SELECT id AS keep_id, user_id, job_id, target_platform,
               ROW_NUMBER() OVER (PARTITION BY user_id, job_id, target_platform
                                  ORDER BY (started_at IS NULL), id) AS rn
        FROM rpa_task
        WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
          AND active_token IS NULL
    ) k
    JOIN (
        SELECT user_id, job_id, target_platform
        FROM rpa_task
        WHERE status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
        GROUP BY user_id, job_id, target_platform
        HAVING COALESCE(SUM(active_token = 'ACTIVE'), 0) = 0
    ) g ON g.user_id = k.user_id AND g.job_id = k.job_id AND g.target_platform = k.target_platform
    WHERE k.rn = 1
) d ON t.id = d.keep_id
SET t.active_token = 'ACTIVE',
    t.updated_at = NOW()
WHERE t.status NOT IN ('SUBMITTED', 'FAILED', 'CANCELLED')
  AND t.active_token IS NULL;