package com.team.resume.rpa;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.team.resume.common.BusinessException;

/**
 * RPA 投递任务状态机。
 * 状态只能由后端变更，非法流转一律 409。
 *
 * 主流程：PENDING → STARTING → WAITING_LOGIN → FILLING → WAITING_CONFIRM → SUBMITTED
 * 中间态（STARTING/WAITING_LOGIN/FILLING）可 PAUSED，恢复时由服务按 current_step 回到原态；
 * 非终态可进入 FAILED / CANCELLED；SUBMITTED / FAILED / CANCELLED 为终态。
 * 只有用户确认且适配器检测到明确成功标识后才能进入 SUBMITTED。
 */
public enum RpaTaskStatus {

    PENDING,
    STARTING,
    WAITING_LOGIN,
    FILLING,
    WAITING_CONFIRM,
    PAUSED,
    SUBMITTED,
    FAILED,
    CANCELLED;

    private static final Map<RpaTaskStatus, Set<RpaTaskStatus>> TRANSITIONS = Map.of(
            PENDING, Set.of(STARTING, CANCELLED),
            STARTING, Set.of(WAITING_LOGIN, PAUSED, FAILED, CANCELLED),
            WAITING_LOGIN, Set.of(FILLING, PAUSED, FAILED, CANCELLED),
            FILLING, Set.of(WAITING_CONFIRM, PAUSED, FAILED, CANCELLED),
            WAITING_CONFIRM, Set.of(SUBMITTED, FAILED, CANCELLED),
            PAUSED, Set.of(STARTING, WAITING_LOGIN, FILLING, FAILED, CANCELLED),
            SUBMITTED, Set.of(),
            FAILED, Set.of(),
            CANCELLED, Set.of());

    /** 终态：不再允许任何流转，active_token 需置 NULL。 */
    public static final Set<RpaTaskStatus> TERMINAL_STATUSES = Set.of(SUBMITTED, FAILED, CANCELLED);

    /** 可从 PAUSED 恢复到的执行态（恢复目标由 current_step 决定，必须落在本集合内）。 */
    public static final Set<RpaTaskStatus> RESUMABLE_STATUSES = Set.of(STARTING, WAITING_LOGIN, FILLING);

    public boolean canTransitionTo(RpaTaskStatus target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public boolean isTerminal() {
        return TERMINAL_STATUSES.contains(this);
    }

    public List<String> allowedTargets() {
        return TRANSITIONS.getOrDefault(this, Set.of()).stream()
                .map(Enum::name)
                .sorted()
                .toList();
    }

    public static RpaTaskStatus from(String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(400, "RPA 任务状态不能为空");
        }
        try {
            return RpaTaskStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(400, "非法的 RPA 任务状态：" + value);
        }
    }
}
