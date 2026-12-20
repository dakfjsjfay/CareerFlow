package com.team.resume.rpa.controller;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.team.resume.common.PageResult;
import com.team.resume.common.Result;
import com.team.resume.rpa.dto.ConfirmRpaTaskRequest;
import com.team.resume.rpa.dto.CreateRpaTaskRequest;
import com.team.resume.rpa.service.RpaExecutionService;
import com.team.resume.rpa.service.RpaLogService;
import com.team.resume.rpa.service.RpaTaskService;
import com.team.resume.rpa.vo.RpaLogVO;
import com.team.resume.rpa.vo.RpaTaskDetailVO;
import com.team.resume.rpa.vo.RpaTaskVO;

import jakarta.validation.Valid;

/**
 * RPA 智能投递接口（docs/api.md §17）：
 * POST /api/rpa/tasks                 创建投递任务
 * GET  /api/rpa/tasks                 任务列表（分页 + status 筛选）
 * GET  /api/rpa/tasks/{id}            任务详情（含浏览器实时岗位信息）
 * POST /api/rpa/tasks/{id}/start      启动（仅 PENDING）
 * POST /api/rpa/tasks/{id}/pause      暂停（执行中状态）
 * POST /api/rpa/tasks/{id}/resume     继续（仅 PAUSED，按 current_step 恢复）
 * POST /api/rpa/tasks/{id}/cancel     取消（非终态）
 * POST /api/rpa/tasks/{id}/confirm    用户确认提交（仅 WAITING_CONFIRM）
 * GET  /api/rpa/tasks/{id}/logs       执行日志增量拉取（afterId）
 * POST /api/rpa/tasks/{id}/message    重新生成 AI 投递话术（PENDING/PAUSED）
 * 所有接口要求登录，归属校验失败一律 404。
 */
@RestController
@RequestMapping("/api/rpa/tasks")
public class RpaTaskController {

    private final RpaTaskService taskService;
    private final RpaExecutionService executionService;
    private final RpaLogService logService;

    public RpaTaskController(RpaTaskService taskService,
                             RpaExecutionService executionService,
                             RpaLogService logService) {
        this.taskService = taskService;
        this.executionService = executionService;
        this.logService = logService;
    }

    @PostMapping
    public Result<RpaTaskVO> create(@AuthenticationPrincipal Long userId,
                                    @Valid @RequestBody CreateRpaTaskRequest request) {
        return Result.ok(taskService.create(userId, request));
    }

    @GetMapping
    public Result<PageResult<RpaTaskVO>> list(
            @AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status) {
        return Result.ok(taskService.list(userId, page, size, status));
    }

    @GetMapping("/{id}")
    public Result<RpaTaskDetailVO> detail(@AuthenticationPrincipal Long userId,
                                          @PathVariable("id") Long id) {
        RpaTaskDetailVO detail = new RpaTaskDetailVO();
        detail.setTask(taskService.detail(userId, id));
        detail.setReadJobInfo(executionService.currentJobInfo(userId, id));
        return Result.ok(detail);
    }

    @PostMapping("/{id}/start")
    public Result<RpaTaskVO> start(@AuthenticationPrincipal Long userId,
                                   @PathVariable("id") Long id) {
        return Result.ok(executionService.start(userId, id));
    }

    @PostMapping("/{id}/pause")
    public Result<RpaTaskVO> pause(@AuthenticationPrincipal Long userId,
                                   @PathVariable("id") Long id) {
        return Result.ok(executionService.pause(userId, id));
    }

    @PostMapping("/{id}/resume")
    public Result<RpaTaskVO> resume(@AuthenticationPrincipal Long userId,
                                    @PathVariable("id") Long id) {
        return Result.ok(executionService.resume(userId, id));
    }

    @PostMapping("/{id}/cancel")
    public Result<RpaTaskVO> cancel(@AuthenticationPrincipal Long userId,
                                    @PathVariable("id") Long id) {
        return Result.ok(executionService.cancel(userId, id));
    }

    @PostMapping("/{id}/confirm")
    public Result<RpaExecutionService.ConfirmResult> confirm(@AuthenticationPrincipal Long userId,
                                                             @PathVariable("id") Long id,
                                                             @Valid @RequestBody ConfirmRpaTaskRequest request) {
        return Result.ok(executionService.confirm(userId, id, request));
    }

    @GetMapping("/{id}/logs")
    public Result<List<RpaLogVO>> logs(@AuthenticationPrincipal Long userId,
                                       @PathVariable("id") Long id,
                                       @RequestParam(defaultValue = "0") long afterId,
                                       @RequestParam(defaultValue = "100") int limit) {
        taskService.requireOwnedTask(userId, id);
        return Result.ok(logService.listAfter(id, afterId, limit));
    }

    @PostMapping("/{id}/message")
    public Result<RpaTaskVO> regenerateMessage(@AuthenticationPrincipal Long userId,
                                               @PathVariable("id") Long id) {
        return Result.ok(taskService.regenerateMessage(userId, id));
    }
}
