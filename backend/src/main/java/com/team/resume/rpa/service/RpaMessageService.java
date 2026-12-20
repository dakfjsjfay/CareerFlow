package com.team.resume.rpa.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.team.resume.common.BusinessException;
import com.team.resume.job.entity.Job;
import com.team.resume.job.mapper.JobMapper;
import com.team.resume.matching.dto.AdviceRequest;
import com.team.resume.matching.service.MatchAdviceService;

/**
 * RPA 投递话术生成。
 * 直接复用 MatchAdviceService：AI 话术已带防编造校验，
 * 出现未确认/缺失技能时会自动回退到确定性话术（docs/api.md §9.2）。
 * 岗位未解析 JD 或 AI 不可用等异常情况下，回退为只含岗位事实的固定话术。
 */
@Service
public class RpaMessageService {

    private static final Logger log = LoggerFactory.getLogger(RpaMessageService.class);

    private final MatchAdviceService matchAdviceService;
    private final JobMapper jobMapper;

    public RpaMessageService(MatchAdviceService matchAdviceService, JobMapper jobMapper) {
        this.matchAdviceService = matchAdviceService;
        this.jobMapper = jobMapper;
    }

    public String generate(Long userId, Long jobId, Long resumeVersionId) {
        try {
            AdviceRequest request = new AdviceRequest();
            request.setJobId(jobId);
            request.setResumeVersionId(resumeVersionId);
            String pitch = matchAdviceService.advice(userId, request).getPitchMessage();
            if (pitch != null && !pitch.isBlank()) {
                return pitch;
            }
        } catch (BusinessException e) {
            log.info("RPA 话术生成回退确定性话术：{}", e.getMessage());
        } catch (Exception e) {
            log.warn("RPA 话术生成异常，回退确定性话术：{}", e.getMessage());
        }
        return deterministicMessage(jobId);
    }

    /** 只使用岗位表中的真实字段，不编造任何技能信息 */
    private String deterministicMessage(Long jobId) {
        Job job = jobMapper.selectById(jobId);
        String company = job != null && job.getCompany() != null ? job.getCompany() : "贵公司";
        String position = job != null && job.getPosition() != null ? job.getPosition() : "该岗位";
        return "您好，我对" + company + "的「" + position + "」岗位很感兴趣，"
                + "我的简历已附上，期待有机会进一步沟通，谢谢！";
    }
}
