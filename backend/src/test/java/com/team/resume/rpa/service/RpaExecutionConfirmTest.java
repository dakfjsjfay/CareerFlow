package com.team.resume.rpa.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Page;
import com.team.resume.application.dto.CreateApplicationRequest;
import com.team.resume.application.service.ApplicationService;
import com.team.resume.application.vo.ApplicationVO;
import com.team.resume.common.BusinessException;
import com.team.resume.resume.mapper.ResumeMapper;
import com.team.resume.resume.mapper.ResumeVersionMapper;
import com.team.resume.resume.service.ResumePdfExporter;
import com.team.resume.rpa.adapter.RecruitPlatformAdapter;
import com.team.resume.rpa.adapter.SubmitResult;
import com.team.resume.rpa.browser.BrowserSession;
import com.team.resume.rpa.browser.BrowserSessionManager;
import com.team.resume.rpa.dto.ConfirmRpaTaskRequest;
import com.team.resume.rpa.entity.RpaTask;
import com.team.resume.rpa.mapper.RpaTaskMapper;
import com.team.resume.rpa.vo.RpaTaskVO;
import com.team.resume.rpa.RpaTaskStatus;

/**
 * confirm 幂等与业务一致性单测：
 * 两级业务锁、SUBMITTED 幂等、application_id 条件回填、异常分层补偿、BOSS UNKNOWN 语义保持。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RpaExecutionConfirmTest {

    private static final long USER_ID = 5L;
    private static final long TASK_ID = 11L;
    private static final long JOB_ID = 3L;
    private static final long VERSION_ID = 9L;
    private static final long APPLICATION_ID = 7L;

    @Mock
    private RpaTaskService taskService;
    @Mock
    private RpaTaskMapper taskMapper;
    @Mock
    private RpaLogService logService;
    @Mock
    private BrowserSessionManager sessionManager;
    @Mock
    private ApplicationService applicationService;
    @Mock
    private ResumeMapper resumeMapper;
    @Mock
    private ResumeVersionMapper resumeVersionMapper;
    @Mock
    private ResumePdfExporter pdfExporter;
    @Mock
    private ThreadPoolTaskExecutor executor;

    private RpaExecutionService service;
    private BrowserSession session;
    private RecruitPlatformAdapter adapter;
    private final AtomicReference<RpaTask> state = new AtomicReference<>();

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), RpaTask.class);
    }

    @BeforeEach
    void setUp() {
        service = new RpaExecutionService(taskService, taskMapper, logService, sessionManager,
                applicationService, resumeMapper, resumeVersionMapper, pdfExporter,
                new ObjectMapper(), executor);
        session = mock(BrowserSession.class);
        adapter = mock(RecruitPlatformAdapter.class);
        state.set(task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK"));
        baseStubs();
    }

    private void baseStubs() {
        lenient().when(taskService.requireOwnedTask(anyLong(), anyLong())).thenAnswer(inv -> state.get());
        lenient().when(taskMapper.selectById(any())).thenAnswer(inv -> state.get());
        lenient().when(sessionManager.get(anyLong())).thenReturn(session);
        lenient().when(session.getPage()).thenReturn(mock(Page.class));
        lenient().when(session.call(anyString(), any(), anyLong())).thenAnswer(inv ->
                ((Callable<?>) inv.getArgument(1)).call());
        lenient().when(taskService.adapterFor(anyString())).thenReturn(adapter);
        lenient().when(adapter.submit(any())).thenReturn(SubmitResult.SUCCESS);
        lenient().when(applicationService.existsByUserAndJob(anyLong(), anyLong())).thenReturn(false);
        lenient().when(taskService.updateStep(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(taskService.detail(anyLong(), anyLong())).thenReturn(mock(RpaTaskVO.class));
        lenient().when(taskMapper.update(any(), any())).thenReturn(1);
        ApplicationVO created = mock(ApplicationVO.class);
        lenient().when(created.getId()).thenReturn(APPLICATION_ID);
        lenient().when(applicationService.create(anyLong(), any())).thenReturn(created);
        lenient().when(taskService.transition(any(), any(), any())).thenAnswer(inv -> {
            RpaTask origin = inv.getArgument(0);
            RpaTaskStatus target = inv.getArgument(1);
            RpaTask updated = task(target, origin.getApplicationId(), origin.getTargetPlatform());
            state.set(updated);
            return updated;
        });
    }

    private static RpaTask task(RpaTaskStatus status, Long applicationId, String platform) {
        RpaTask task = new RpaTask();
        task.setId(TASK_ID);
        task.setUserId(USER_ID);
        task.setJobId(JOB_ID);
        task.setResumeVersionId(VERSION_ID);
        task.setTargetPlatform(platform);
        task.setStatus(status.name());
        task.setApplicationId(applicationId);
        task.setCurrentStep("WAIT_CONFIRM");
        return task;
    }

    private static ConfirmRpaTaskRequest submitRequest() {
        ConfirmRpaTaskRequest request = new ConfirmRpaTaskRequest();
        request.setAction("SUBMIT");
        return request;
    }

    @Test
    @DisplayName("正常确认：创建一条投递记录、条件回填写入、进入 SUBMITTED")
    void normalConfirmCreatesApplicationAndSubmits() {
        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("SUCCESS", result.result());
        verify(applicationService, times(1)).create(eq(USER_ID), any());
        verify(taskMapper, times(1)).update(any(), any());
        verify(taskMapper, never()).updateById(any(RpaTask.class));
        verify(taskService, times(1)).transition(any(), eq(RpaTaskStatus.SUBMITTED), anyString());
        verify(sessionManager, times(1)).close(TASK_ID);
        assertEquals(RpaTaskStatus.SUBMITTED.name(), state.get().getStatus());
        assertEquals(APPLICATION_ID, state.get().getApplicationId());
        ArgumentCaptor<CreateApplicationRequest> captor = ArgumentCaptor.forClass(CreateApplicationRequest.class);
        verify(applicationService).create(eq(USER_ID), captor.capture());
        assertEquals("RPA_LOCAL_MOCK", captor.getValue().getChannel());
    }

    @Test
    @DisplayName("未知平台：渠道不冒认为 JOB_BOARD，回退 MANUAL 并记告警")
    void unknownPlatformFallsBackToManualChannel() {
        state.set(task(RpaTaskStatus.WAITING_CONFIRM, null, "UNKNOWN_PLATFORM"));

        service.confirm(USER_ID, TASK_ID, submitRequest());

        ArgumentCaptor<CreateApplicationRequest> captor = ArgumentCaptor.forClass(CreateApplicationRequest.class);
        verify(applicationService).create(eq(USER_ID), captor.capture());
        assertEquals("MANUAL", captor.getValue().getChannel());
    }

    @Test
    @DisplayName("BOSS 平台确认：投递记录渠道记为 JOB_BOARD")
    void bossConfirmUsesJobBoardChannel() {
        state.set(task(RpaTaskStatus.WAITING_CONFIRM, null, "BOSS_ZHIPIN"));

        service.confirm(USER_ID, TASK_ID, submitRequest());

        ArgumentCaptor<CreateApplicationRequest> captor = ArgumentCaptor.forClass(CreateApplicationRequest.class);
        verify(applicationService).create(eq(USER_ID), captor.capture());
        assertEquals("JOB_BOARD", captor.getValue().getChannel());
    }

    @Test
    @DisplayName("同一任务重复确认：submit 与 create 各只执行一次，第二次幂等返回")
    void repeatedConfirmIsIdempotent() {
        service.confirm(USER_ID, TASK_ID, submitRequest());
        var second = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("SUCCESS", second.result());
        verify(adapter, times(1)).submit(any());
        verify(applicationService, times(1)).create(eq(USER_ID), any());
        verify(sessionManager, times(1)).close(TASK_ID);
    }

    @Test
    @DisplayName("SUBMITTED 且已绑定 applicationId：幂等返回，不调用 submit")
    void submittedWithApplicationIsIdempotent() {
        state.set(task(RpaTaskStatus.SUBMITTED, APPLICATION_ID, "BOSS_ZHIPIN"));

        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("SUCCESS", result.result());
        verify(adapter, never()).submit(any());
        verify(applicationService, never()).create(anyLong(), any());
        verify(taskMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("SUBMITTED 但 applicationId 为空：返回一致性异常，不重复提交")
    void submittedWithoutApplicationIdThrowsConsistencyError() {
        state.set(task(RpaTaskStatus.SUBMITTED, null, "LOCAL_MOCK"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, TASK_ID, submitRequest()));

        assertTrue(error.getMessage().contains("未绑定投递记录"), error.getMessage());
        verify(adapter, never()).submit(any());
        verify(applicationService, never()).create(anyLong(), any());
    }

    @Test
    @DisplayName("application_id 已绑定其它记录：拒绝覆盖并报告冲突")
    void backfillConflictNeverOverwrites() {
        when(taskMapper.update(any(), any())).thenReturn(0);
        when(taskMapper.selectById(any())).thenReturn(
                task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK"),
                task(RpaTaskStatus.WAITING_CONFIRM, 99L, "LOCAL_MOCK"),
                task(RpaTaskStatus.WAITING_CONFIRM, 99L, "LOCAL_MOCK"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, TASK_ID, submitRequest()));

        assertTrue(error.getMessage().contains("绑定冲突"), error.getMessage());
        verify(taskMapper, never()).updateById(any(RpaTask.class));
        verify(taskService, never()).transition(any(), eq(RpaTaskStatus.SUBMITTED), anyString());
    }

    @Test
    @DisplayName("投递记录创建失败（唯一键冲突）：任务保持 WAITING_CONFIRM，不进入 SUBMITTED 也不标 FAILED")
    void applicationCreateConflictKeepsTaskWaiting() {
        when(applicationService.create(anyLong(), any()))
                .thenThrow(new BusinessException(409, "该岗位已存在投递记录"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, TASK_ID, submitRequest()));

        assertEquals(409, error.getCode());
        verify(taskMapper, never()).update(any(), any());
        verify(taskService, never()).transition(any(), eq(RpaTaskStatus.SUBMITTED), anyString());
        verify(taskService, never()).fail(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("投递记录已创建但状态流转失败：补偿补齐后仍返回成功，不被标记 FAILED")
    void transitionFailureIsCompensated() {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("数据库瞬时不可用");
            }
            RpaTask origin = inv.getArgument(0);
            RpaTask updated = task(RpaTaskStatus.SUBMITTED, origin.getApplicationId(), "LOCAL_MOCK");
            state.set(updated);
            return updated;
        }).when(taskService).transition(any(), any(), any());

        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("SUCCESS", result.result());
        verify(taskService, times(2)).transition(any(), eq(RpaTaskStatus.SUBMITTED), anyString());
        verify(taskService, never()).fail(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("投递记录已创建但补偿也失败：保留现场并报一致性错误，绝不标 FAILED")
    void failedCompensationKeepsSceneAndReports() {
        when(taskMapper.update(any(), any())).thenReturn(1, 0, 0);
        when(taskMapper.selectById(any())).thenReturn(
                task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK"),
                task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK"),
                task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK"));
        doThrow(new IllegalStateException("状态流转失败"))
                .when(taskService).transition(any(), any(), any());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, TASK_ID, submitRequest()));

        assertTrue(error.getMessage().contains("人工核查"), error.getMessage());
        verify(taskService, never()).fail(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("UNKNOWN：任务保持 WAITING_CONFIRM，不创建投递记录、不关会话")
    void unknownKeepsWaitingConfirm() {
        when(adapter.submit(any())).thenReturn(SubmitResult.UNKNOWN);

        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("UNKNOWN", result.result());
        verify(applicationService, never()).create(anyLong(), any());
        verify(taskService, never()).transition(any(), any(), any());
        verify(taskService, never()).fail(any(), anyString(), anyString());
        verify(sessionManager, never()).close(anyLong());
        assertEquals(RpaTaskStatus.WAITING_CONFIRM.name(), state.get().getStatus());
    }

    @Test
    @DisplayName("BLOCKED：保持原有 FAILED 处理")
    void blockedMarksFailed() {
        when(adapter.submit(any())).thenReturn(SubmitResult.BLOCKED);

        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("UNKNOWN", result.result());
        verify(taskService, times(1)).fail(any(), anyString(), anyString());
        verify(sessionManager, times(1)).close(TASK_ID);
        verify(applicationService, never()).create(anyLong(), any());
    }

    @Test
    @DisplayName("提交过程抛异常且未创建投递记录：按状态机标记 FAILED")
    void exceptionWithoutApplicationMarksFailed() {
        doThrow(new IllegalStateException("浏览器断开"))
                .when(session).call(anyString(), any(), anyLong());

        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("UNKNOWN", result.result());
        verify(taskService, times(1)).fail(any(), anyString(), anyString());
        verify(applicationService, never()).create(anyLong(), any());
        verify(sessionManager, times(1)).close(TASK_ID);
    }

    @Test
    @DisplayName("任务归属校验：他人任务不进入任何提交流程")
    void foreignTaskIsRejected() {
        when(taskService.requireOwnedTask(anyLong(), anyLong()))
                .thenThrow(new BusinessException(404, "任务不存在"));

        assertThrows(BusinessException.class, () -> service.confirm(999L, TASK_ID, submitRequest()));
        verify(sessionManager, never()).get(anyLong());
        verify(adapter, never()).submit(any());
    }

    @Test
    @DisplayName("BOSS UNKNOWN 语义回归：仍停留在 WAITING_CONFIRM")
    void bossUnknownStaysWaitingConfirm() {
        state.set(task(RpaTaskStatus.WAITING_CONFIRM, null, "BOSS_ZHIPIN"));
        when(adapter.submit(any())).thenReturn(SubmitResult.UNKNOWN);

        var result = service.confirm(USER_ID, TASK_ID, submitRequest());

        assertEquals("UNKNOWN", result.result());
        assertEquals(RpaTaskStatus.WAITING_CONFIRM.name(), state.get().getStatus());
        verify(applicationService, never()).create(anyLong(), any());
    }

    @Test
    @DisplayName("同一用户同一岗位不同任务并发确认：只提交一次、只创建一条记录")
    void concurrentConfirmsOfSameJobSubmitOnce() throws Exception {
        long secondTaskId = 22L;
        RpaTask first = task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK");
        RpaTask second = task(RpaTaskStatus.WAITING_CONFIRM, null, "LOCAL_MOCK");
        second.setId(secondTaskId);
        when(taskService.requireOwnedTask(anyLong(), anyLong()))
                .thenAnswer(inv -> inv.getArgument(1, Long.class) == TASK_ID ? first : second);
        when(taskMapper.selectById(any()))
                .thenAnswer(inv -> inv.getArgument(0, Long.class) == TASK_ID ? first : second);
        when(applicationService.existsByUserAndJob(anyLong(), anyLong())).thenReturn(false, true);
        AtomicInteger submits = new AtomicInteger();
        when(adapter.submit(any())).thenAnswer(inv -> {
            submits.incrementAndGet();
            Thread.sleep(150);
            return SubmitResult.SUCCESS;
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<String> firstResult = new AtomicReference<>();
        AtomicReference<String> secondResult = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        pool.submit(() -> runConfirm(start, TASK_ID, firstResult, failure));
        pool.submit(() -> runConfirm(start, secondTaskId, secondResult, failure));
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "并发确认应在 10 秒内完成");

        assertEquals(null, failure.get(), () -> "并发确认不应抛未预期异常：" + failure.get());
        // 两个线程谁先拿到 job 锁不确定：只允许一成一败，且失败方必须是业务冲突 409
        java.util.List<String> results = java.util.List.of(firstResult.get(), secondResult.get());
        assertEquals(1, results.stream().filter("SUCCESS"::equals).count(),
                () -> "同一岗位并发确认只允许一个成功，实际=" + results);
        assertEquals(1, results.stream().filter("CONFLICT-409"::equals).count(),
                () -> "失败方应返回业务冲突 409，实际=" + results);
        assertEquals(1, submits.get(), "同一岗位只允许触发一次页面提交");
        verify(applicationService, times(1)).create(eq(USER_ID), any());
    }

    private void runConfirm(CountDownLatch start, long taskId,
                            AtomicReference<String> result, AtomicReference<Throwable> failure) {
        try {
            start.await(5, TimeUnit.SECONDS);
            result.set(service.confirm(USER_ID, taskId, submitRequest()).result());
        } catch (BusinessException e) {
            result.set("CONFLICT-" + e.getCode());
        } catch (Throwable e) {
            failure.set(e);
        }
    }
}