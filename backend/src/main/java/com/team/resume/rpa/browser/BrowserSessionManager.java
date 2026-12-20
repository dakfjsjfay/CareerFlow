package com.team.resume.rpa.browser;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.team.resume.common.BusinessException;

import jakarta.annotation.PreDestroy;

/**
 * 浏览器会话管理：taskId → BrowserSession。
 * - 全局最多 2 个活动会话（与执行线程池一致）；
 * - 看门狗每分钟巡检，闲置超过 30 分钟的会话强制关闭，
 *   执行线程在下一步边界会发现会话关闭并将任务标记失败。
 */
@Component
public class BrowserSessionManager {

    private static final Logger log = LoggerFactory.getLogger(BrowserSessionManager.class);

    private static final int MAX_SESSIONS = 2;
    private static final long IDLE_TIMEOUT_MS = 30L * 60 * 1000;

    private final Map<Long, BrowserSession> sessions = new ConcurrentHashMap<>();

    public synchronized BrowserSession open(Long taskId) {
        BrowserSession existing = sessions.get(taskId);
        if (existing != null && existing.isAlive()) {
            existing.touch();
            return existing;
        }
        long alive = sessions.values().stream().filter(BrowserSession::isAlive).count();
        if (alive >= MAX_SESSIONS) {
            throw new BusinessException(409, "同时进行的智能投递任务过多，请稍后再试");
        }
        BrowserSession session = BrowserSession.launch();
        sessions.put(taskId, session);
        return session;
    }

    public BrowserSession get(Long taskId) {
        BrowserSession session = sessions.get(taskId);
        return session != null && session.isAlive() ? session : null;
    }

    public void touch(Long taskId) {
        BrowserSession session = sessions.get(taskId);
        if (session != null) {
            session.touch();
        }
    }

    public void close(Long taskId) {
        BrowserSession session = sessions.remove(taskId);
        if (session != null) {
            session.close();
        }
    }

    @Scheduled(fixedDelay = 60_000)
    public void evictIdleSessions() {
        sessions.forEach((taskId, session) -> {
            if (!session.isAlive()) {
                sessions.remove(taskId, session);
                return;
            }
            if (session.idleMillis() > IDLE_TIMEOUT_MS) {
                log.warn("RPA 会话闲置超时，强制关闭：taskId={}", taskId);
                sessions.remove(taskId, session);
                session.close();
            }
        });
    }

    @PreDestroy
    public void shutdown() {
        sessions.forEach((taskId, session) -> session.close());
        sessions.clear();
    }
}
