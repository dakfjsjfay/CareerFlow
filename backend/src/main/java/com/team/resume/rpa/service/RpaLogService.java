package com.team.resume.rpa.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.team.resume.rpa.entity.RpaTask;
import com.team.resume.rpa.entity.RpaTaskLog;
import com.team.resume.rpa.mapper.RpaTaskLogMapper;
import com.team.resume.rpa.vo.RpaLogVO;

/**
 * RPA 执行日志：只记录步骤、级别与结果描述。
 * 严禁写入账号密码、Cookie、Token 等敏感认证信息。
 */
@Service
public class RpaLogService {

    public static final String LEVEL_INFO = "INFO";
    public static final String LEVEL_WARN = "WARN";
    public static final String LEVEL_ERROR = "ERROR";

    private static final int MAX_MESSAGE_LENGTH = 1000;

    private final RpaTaskLogMapper logMapper;

    public RpaLogService(RpaTaskLogMapper logMapper) {
        this.logMapper = logMapper;
    }

    public void info(RpaTask task, String step, String message) {
        append(task, step, LEVEL_INFO, message);
    }

    public void warn(RpaTask task, String step, String message) {
        append(task, step, LEVEL_WARN, message);
    }

    public void error(RpaTask task, String step, String message) {
        append(task, step, LEVEL_ERROR, message);
    }

    private void append(RpaTask task, String step, String level, String message) {
        RpaTaskLog entry = new RpaTaskLog();
        entry.setTaskId(task.getId());
        entry.setUserId(task.getUserId());
        entry.setJobId(task.getJobId());
        entry.setResumeVersionId(task.getResumeVersionId());
        entry.setStep(step);
        entry.setLevel(level);
        entry.setMessage(truncate(message));
        logMapper.insert(entry);
    }

    /** 增量拉取：afterId 之后的日志，按 id 升序，供前端轮询 */
    public List<RpaLogVO> listAfter(Long taskId, long afterId, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return logMapper.selectList(new LambdaQueryWrapper<RpaTaskLog>()
                        .eq(RpaTaskLog::getTaskId, taskId)
                        .gt(RpaTaskLog::getId, afterId)
                        .orderByAsc(RpaTaskLog::getId)
                        .last("LIMIT " + safeLimit))
                .stream()
                .map(this::toVO)
                .toList();
    }

    private RpaLogVO toVO(RpaTaskLog entry) {
        RpaLogVO vo = new RpaLogVO();
        vo.setId(entry.getId());
        vo.setStep(entry.getStep());
        vo.setLevel(entry.getLevel());
        vo.setMessage(entry.getMessage());
        vo.setCreatedAt(entry.getCreatedAt());
        return vo;
    }

    private static String truncate(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= MAX_MESSAGE_LENGTH
                ? message
                : message.substring(0, MAX_MESSAGE_LENGTH);
    }
}
