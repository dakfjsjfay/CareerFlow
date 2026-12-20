package com.team.resume.rpa.browser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.team.resume.common.BusinessException;

/**
 * 会话线程归属约束测试（不启动真实浏览器，仅验证调度语义）：
 * 所有页面操作必须在 rpa-session-* 线程执行、允许重入、关闭后拒绝新调用、超时即作废会话。
 */
class BrowserSessionThreadAffinityTest {

    private BrowserSession session;

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void callRunsOnSessionThread() {
        session = new BrowserSession();
        AtomicReference<String> threadName = new AtomicReference<>();
        session.call("记录线程", () -> {
            threadName.set(Thread.currentThread().getName());
            return null;
        });
        assertTrue(threadName.get().startsWith("rpa-session-"), "实际线程：" + threadName.get());
    }

    @Test
    void reentrantCallExecutesInlineWithoutDeadlock() throws Exception {
        session = new BrowserSession();
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<String> inner = new AtomicReference<>();
        session.call("外层", () -> {
            // 会话线程内重入：必须直接执行，若走队列会自己等自己
            inner.set(session.call("内层", () -> "ok", 1_000));
            finished.countDown();
            return null;
        });
        assertTrue(finished.await(3, TimeUnit.SECONDS));
        assertEquals("ok", inner.get());
    }

    @Test
    void callIsRejectedAfterClose() {
        session = new BrowserSession();
        session.close();
        BusinessException error = assertThrows(BusinessException.class,
                () -> session.call("关闭后调用", () -> "should-not-run"));
        assertTrue(error.getMessage().contains("已关闭"), error.getMessage());
    }

    @Test
    void isAliveIsTrueWhileCallIsRunning() throws Exception {
        session = new BrowserSession();
        CountDownLatch started = new CountDownLatch(1);
        Thread runner = new Thread(() -> session.call("长任务", () -> {
            started.countDown();
            Thread.sleep(600);
            return null;
        }, 5_000));
        runner.start();
        assertTrue(started.await(2, TimeUnit.SECONDS));
        // 会话线程正在执行：不探测、不阻塞，直接按存活处理
        assertTrue(session.isAlive());
        runner.join(3_000);
        assertFalse(runner.isAlive());
    }

    @Test
    void timeoutAbandonsSession() {
        session = new BrowserSession();
        BusinessException error = assertThrows(BusinessException.class,
                () -> session.call("超时任务", () -> {
                    Thread.sleep(2_000);
                    return null;
                }, 100));
        assertNotNull(error.getMessage());
        assertTrue(error.getMessage().contains("超时"), error.getMessage());
        // 超时后会话作废，不再接受新调用
        assertThrows(BusinessException.class, () -> session.call("超时后调用", () -> "x"));
    }

    @Test
    void concurrentCloseIsIdempotent() throws Exception {
        session = new BrowserSession();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                session.close();
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            // 并发重复 close 不得抛异常（清理由 CAS 保证只执行一次）
            future.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        assertThrows(BusinessException.class, () -> session.call("并发关闭后调用", () -> "x"));
    }

    @Test
    void queuedTaskAcceptedBeforeCloseIsAbortedInsideSessionThread() throws Exception {
        session = new BrowserSession();
        CountDownLatch blockerStarted = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);
        Thread blocker = new Thread(() -> session.call("占住会话线程", () -> {
            blockerStarted.countDown();
            releaseBlocker.await();
            return null;
        }, 5_000));
        blocker.start();
        assertTrue(blockerStarted.await(2, TimeUnit.SECONDS));

        AtomicReference<Throwable> queuedError = new AtomicReference<>();
        Thread queued = new Thread(() -> {
            try {
                session.call("排队任务", () -> "ran");
            } catch (RuntimeException e) {
                queuedError.set(e);
            }
        });
        queued.start();
        Thread.sleep(150); // 保证排队任务已入队，再触发关闭

        Thread closer = new Thread(session::close);
        closer.start();
        Thread.sleep(100);
        releaseBlocker.countDown(); // 放行阻塞任务，队列依次执行：排队任务 → 清理

        queued.join(5_000);
        closer.join(5_000);
        blocker.join(5_000);
        // 入队后才关闭的任务必须在会话线程内二次校验处被拒绝，而不是操作已释放的对象
        assertNotNull(queuedError.get());
        assertTrue(queuedError.get() instanceof BusinessException, "实际：" + queuedError.get());
        assertTrue(queuedError.get().getMessage().contains("已关闭"), queuedError.get().getMessage());
    }
}