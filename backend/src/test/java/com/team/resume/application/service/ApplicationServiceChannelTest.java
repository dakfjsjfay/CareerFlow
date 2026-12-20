package com.team.resume.application.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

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

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.team.resume.application.dto.CreateApplicationRequest;
import com.team.resume.application.entity.ApplicationHistory;
import com.team.resume.application.entity.JobApplication;
import com.team.resume.application.mapper.ApplicationHistoryMapper;
import com.team.resume.application.mapper.JobApplicationMapper;
import com.team.resume.common.BusinessException;
import com.team.resume.job.entity.Job;
import com.team.resume.job.mapper.JobMapper;
import com.team.resume.resume.entity.Resume;
import com.team.resume.resume.entity.ResumeVersion;
import com.team.resume.resume.mapper.ResumeMapper;
import com.team.resume.resume.mapper.ResumeVersionMapper;

/**
 * 投递渠道：不传时保持 MANUAL（旧调用不受影响），合法值归一化，非法值 400 且不落库。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ApplicationServiceChannelTest {

    private static final Long USER_ID = 17L;
    private static final Long JOB_ID = 4L;
    private static final Long VERSION_ID = 19L;

    @Mock
    private JobApplicationMapper applicationMapper;
    @Mock
    private ApplicationHistoryMapper historyMapper;
    @Mock
    private JobMapper jobMapper;
    @Mock
    private ResumeMapper resumeMapper;
    @Mock
    private ResumeVersionMapper resumeVersionMapper;

    private ApplicationService service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), JobApplication.class);
    }

    @BeforeEach
    void setUp() {
        service = new ApplicationService(applicationMapper, historyMapper, jobMapper, resumeMapper, resumeVersionMapper);

        Job job = new Job();
        job.setId(JOB_ID);
        job.setCompany("云帆科技（模拟企业）");
        job.setPosition("前端开发工程师（校招）");
        ResumeVersion version = new ResumeVersion();
        version.setId(VERSION_ID);
        version.setResumeId(3L);
        version.setVersionNumber(1);
        Resume resume = new Resume();
        resume.setId(3L);
        resume.setUserId(USER_ID);

        lenient().when(jobMapper.selectById(any())).thenReturn(job);
        lenient().when(resumeVersionMapper.selectById(any())).thenReturn(version);
        lenient().when(resumeMapper.selectById(any())).thenReturn(resume);
        lenient().when(applicationMapper.selectCount(any())).thenReturn(0L);
        lenient().when(applicationMapper.insert(any(JobApplication.class))).thenAnswer(inv -> {
            JobApplication inserted = inv.getArgument(0);
            inserted.setId(99L);
            return 1;
        });
        lenient().when(historyMapper.insert(any(ApplicationHistory.class))).thenReturn(1);
    }

    private CreateApplicationRequest request(String channel) {
        CreateApplicationRequest request = new CreateApplicationRequest();
        request.setJobId(JOB_ID);
        request.setResumeVersionId(VERSION_ID);
        request.setChannel(channel);
        return request;
    }

    private String insertedChannel() {
        ArgumentCaptor<JobApplication> captor = ArgumentCaptor.forClass(JobApplication.class);
        verify(applicationMapper).insert(captor.capture());
        return captor.getValue().getChannel();
    }

    @Test
    @DisplayName("不传渠道：默认 MANUAL，旧的手工投递行为不变")
    void defaultChannelIsManual() {
        service.create(USER_ID, request(null));

        assertEquals("MANUAL", insertedChannel());
    }

    @Test
    @DisplayName("LOCAL_MOCK 确认投递：渠道记为 RPA_LOCAL_MOCK")
    void localMockChannelSupported() {
        service.create(USER_ID, request("RPA_LOCAL_MOCK"));

        assertEquals("RPA_LOCAL_MOCK", insertedChannel());
    }

    @Test
    @DisplayName("小写渠道值：归一化为大写后落库")
    void channelIsNormalized() {
        service.create(USER_ID, request(" job_board "));

        assertEquals("JOB_BOARD", insertedChannel());
    }

    @Test
    @DisplayName("非法渠道：400 且不写任何记录")
    void invalidChannelRejected() {
        BusinessException e = assertThrows(BusinessException.class, () -> service.create(USER_ID, request("RPA_UNKNOWN")));

        assertEquals(400, e.getCode());
        verify(applicationMapper, never()).insert(any(JobApplication.class));
        verify(historyMapper, never()).insert(any(ApplicationHistory.class));
    }
}