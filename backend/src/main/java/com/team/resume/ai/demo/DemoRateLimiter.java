package com.team.resume.ai.demo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

import com.team.resume.common.BusinessException;

/**
 * AI 体验页内存限流（演示环境单实例足够，不引入 Redis）：
 * - 单 IP 每分钟最多 10 次
 * - 单访客（clientToken）每天最多 30 次
 * - 全局每天最多 500 次
 * 超出一律抛出 429，不消耗 AI 调用。
 */
@Component
public class DemoRateLimiter {

    private static final int IP_PER_MINUTE = 10;
    private static final int TOKEN_PER_DAY = 30;
    private static final int GLOBAL_PER_DAY = 500;

    private static final long MINUTE_MS = 60_000;
    private static final long DAY_MS = 86_400_000;

    private final Map<String, AtomicInteger> ipMinuteCounts = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> tokenDayCounts = new ConcurrentHashMap<>();
    private final AtomicInteger globalDayCount = new AtomicInteger();

    private long minuteWindowStart = System.currentTimeMillis();
    private long dayWindowStart = System.currentTimeMillis();

    public synchronized void check(String ip, String clientToken) {
        long now = System.currentTimeMillis();
        if (now - dayWindowStart >= DAY_MS) {
            dayWindowStart = now;
            tokenDayCounts.clear();
            globalDayCount.set(0);
        }
        if (now - minuteWindowStart >= MINUTE_MS) {
            minuteWindowStart = now;
            ipMinuteCounts.clear();
        }
        if (globalDayCount.get() >= GLOBAL_PER_DAY) {
            throw new BusinessException(429, "今日体验总次数已达上限，请明天再来");
        }
        if (countOf(ipMinuteCounts, ip) >= IP_PER_MINUTE) {
            throw new BusinessException(429, "操作太频繁，请稍后再试");
        }
        if (countOf(tokenDayCounts, clientToken) >= TOKEN_PER_DAY) {
            throw new BusinessException(429, "该访客今日体验次数已用完，请明天再来");
        }
        ipMinuteCounts.computeIfAbsent(ip, k -> new AtomicInteger()).incrementAndGet();
        tokenDayCounts.computeIfAbsent(clientToken, k -> new AtomicInteger()).incrementAndGet();
        globalDayCount.incrementAndGet();
    }

    private static int countOf(Map<String, AtomicInteger> counts, String key) {
        AtomicInteger count = counts.get(key);
        return count == null ? 0 : count.get();
    }
}
