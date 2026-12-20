package com.team.resume.rpa.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import com.team.resume.application.mapper.JobApplicationMapper;
import com.team.resume.common.BusinessException;
import com.team.resume.job.entity.Job;
import com.team.resume.job.mapper.JobMapper;
import com.team.resume.resume.entity.Resume;
import com.team.resume.resume.entity.ResumeVersion;
import com.team.resume.resume.mapper.ResumeMapper;
import com.team.resume.resume.mapper.ResumeVersionMapper;
import com.team.resume.rpa.RpaTaskStatus;
import com.team.resume.rpa.adapter.RecruitPlatformAdapter;
import com.team.resume.rpa.dto.CreateRpaTaskRequest;
import com.team.resume.rpa.entity.RpaTask;
import com.team.resume.rpa.mapper.RpaTaskMapper;

/**
 * active_token 防重逻辑单测（阶段三）：
 * 创建写固定占位、重复创建转 409、终态显式释放占位、非终态不动占位。
 */
@ExtendWith(MockitoExtension.class)
class RpaTaskServiceActiveTokenTest {

    @Mock
    private RpaTaskMapper taskMapper;
    @Mock
    private JobMapper jobMapper;
    @Mock
    private ResumeMapper resumeMapper;
    @Mock
    private ResumeVersionMapper resumeVersionMapper;
    @Mock
    private JobApplicationMapper applicationMapper;
    @Mock
    private RpaLogService logService;
    @Mock
    private RpaMessageService messageService;
    @Mock
    private RecruitPlatformAdapter adapter;

    private RpaTaskService service;

    /** 纯单测没有 MyBatis 启动过程，手动初始化实体表信息，lambda 条件构造器才能解析列名 */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), RpaTask.class);
    }

    @BeforeEach
    void setUp() {
        when(adapter.platform()).thenReturn("BOSS_ZHIPIN");
        service = new RpaTaskService(taskMapper, jobMapper, resumeMapper, resumeVersionMapper,
                applicationMapper, logService, messageService, List.of(adapter));
    }

    @Test
    void createWritesFixedActiveToken() {
        stubCreateDependencies();
        service.create(1L, buildRequest());

        ArgumentCaptor<RpaTask> captor = ArgumentCaptor.forClass(RpaTask.class);
        verify(taskMapper).insert(captor.capture());
        assertEquals(RpaTaskService.ACTIVE_TOKEN, captor.getValue().getActiveToken());
        assertEquals(RpaTaskStatus.PENDING.name(), captor.getValue().getStatus());
    }

    @Test
    void createTranslatesDuplicateKeyTo409() {
        stubCreateDependencies();
        doThrow(new DuplicateKeyException("uk_rpa_active")).when(taskMapper).insert(any(RpaTask.class));

        BusinessException error = assertThrows(BusinessException.class, () -> service.create(1L, buildRequest()));
        assertTrue(error.getMessage().contains("已有进行中的智能投递任务"), error.getMessage());
    }

    @Test
    void terminalTransitionUsesSingleAtomicUpdate() {
        RpaTask task = new RpaTask();
        task.setId(9L);
        task.setStatus(RpaTaskStatus.PENDING.name());
        task.setCurrentStep("CREATED");
        task.setActiveToken(RpaTaskService.ACTIVE_TOKEN);

        service.transition(task, RpaTaskStatus.CANCELLED, null);

        // 终态只用一条 UPDATE（含 active_token=NULL），不再有 updateById + 补一条的拆分
        verify(taskMapper).update(isNull(), any());
        verify(taskMapper, never()).updateById(any(RpaTask.class));
        assertNull(task.getActiveToken());
        assertNotNull(task.getFinishedAt());
    }

    @Test
    void failedAndSubmittedPathsAlsoReleaseTokenInOneUpdate() {
        RpaTask failed = new RpaTask();
        failed.setId(10L);
        failed.setStatus(RpaTaskStatus.FILLING.name());
        failed.setCurrentStep("FILL_FORM");
        failed.setActiveToken(RpaTaskService.ACTIVE_TOKEN);
        service.fail(failed, "FILL_FORM", "页面异常");

        verify(taskMapper).update(isNull(), any());
        assertEquals(RpaTaskStatus.FAILED.name(), failed.getStatus());
        assertNull(failed.getActiveToken());
        assertEquals("页面异常", failed.getFailureReason());

        RpaTask submitted = new RpaTask();
        submitted.setId(11L);
        submitted.setStatus(RpaTaskStatus.WAITING_CONFIRM.name());
        submitted.setCurrentStep("WAIT_CONFIRM");
        submitted.setActiveToken(RpaTaskService.ACTIVE_TOKEN);
        service.transition(submitted, RpaTaskStatus.SUBMITTED, "DONE");

        verify(taskMapper, times(2)).update(isNull(), any());
        assertEquals(RpaTaskStatus.SUBMITTED.name(), submitted.getStatus());
        assertNull(submitted.getActiveToken());
    }

    @Test
    void nonTerminalTransitionKeepsActiveToken() {
        RpaTask task = new RpaTask();
        task.setId(9L);
        task.setStatus(RpaTaskStatus.PENDING.name());
        task.setActiveToken(RpaTaskService.ACTIVE_TOKEN);

        service.transition(task, RpaTaskStatus.STARTING, "OPEN_PAGE");

        verify(taskMapper, never()).update(isNull(), any());
        assertEquals(RpaTaskService.ACTIVE_TOKEN, task.getActiveToken());
    }

    private void stubCreateDependencies() {
        when(adapter.urlAllowed(anyString())).thenReturn(true);
        Job job = new Job();
        job.setId(1L);
        job.setCompany("示例公司");
        job.setPosition("后端开发");
        when(jobMapper.selectById(1L)).thenReturn(job);
        ResumeVersion version = new ResumeVersion();
        version.setId(2L);
        version.setResumeId(3L);
        version.setVersionNumber(1);
        when(resumeVersionMapper.selectById(2L)).thenReturn(version);
        Resume resume = new Resume();
        resume.setId(3L);
        resume.setUserId(1L);
        when(resumeMapper.selectById(3L)).thenReturn(resume);
        when(applicationMapper.selectCount(any())).thenReturn(0L);
    }

    private CreateRpaTaskRequest buildRequest() {
        CreateRpaTaskRequest request = new CreateRpaTaskRequest();
        request.setJobId(1L);
        request.setResumeVersionId(2L);
        request.setTargetPlatform("BOSS_ZHIPIN");
        request.setJobUrl("https://www.zhipin.com/job_detail/abc.html");
        request.setApplyMessage("您好，我有相关经验");
        return request;
    }
}