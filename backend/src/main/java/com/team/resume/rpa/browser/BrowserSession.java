package com.team.resume.rpa.browser;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.team.resume.common.BusinessException;

/**
 * 一次 RPA 任务的浏览器会话。
 *
 * 线程归属（Playwright Java 约束：对象非线程安全，必须在创建它的线程上使用）：
 * - 每个会话持有一个独立的单线程执行器 rpa-session-N；
 * - Playwright / Browser / BrowserContext / Page 全部在该线程创建；
 * - 所有页面操作（执行流程、提交、存活探测、关闭）一律通过 {@link #call} 投递到该线程；
 * - HTTP 请求线程、调度线程只允许通过 call 间接操作，禁止直接持有 Page 调用方法；
 * - call 支持会话线程内重入（直接执行），避免线程自等待死锁。
 *
 * 安全约束：
 * - 每次任务使用全新 BrowserContext，不持久化 Cookie / 本地存储，任务结束即销毁；
 * - 不读取、不导出、不记录任何认证信息；
 * - 复用本机 Chrome（channel=chrome），可见窗口（headless=false），用户全程可见操作过程。
 */
public class BrowserSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BrowserSession.class);

    /** 常规页面操作超时；超时视为会话不可用，直接放弃会话 */
    public static final long DEFAULT_CALL_TIMEOUT_MS = 60_000;
    /** 通用提交动作超时（点击发送 / 等待成功标识） */
    public static final long SUBMIT_TIMEOUT_MS = 30_000;
    /** 会话关闭超时 */
    public static final long CLOSE_TIMEOUT_MS = 15_000;
    /** 存活探测超时，超时按存活处理，避免看门狗被阻塞 */
    private static final long PROBE_TIMEOUT_MS = 2_000;

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final int sessionNo = SEQ.incrementAndGet();
    private final ExecutorService thread;
    private final AtomicInteger activeCalls = new AtomicInteger();

    private volatile Thread owner;
    private volatile boolean closed;

    private Playwright playwright;
    private Browser browser;
    private BrowserContext context;
    private Page page;

    private volatile long lastActiveAt = System.currentTimeMillis();
    private volatile Map<String, Object> jobInfo;

    /** 仅供 {@link #launch()} 与同包测试使用：此时只创建会话线程，浏览器对象在会话线程内创建 */
    BrowserSession() {
        ThreadFactory factory = runnable -> {
            Thread worker = new Thread(runnable, "rpa-session-" + sessionNo);
            worker.setDaemon(true);
            return worker;
        };
        this.thread = Executors.newSingleThreadExecutor(factory);
    }

    /**
     * 拉起可见浏览器：整段创建过程在会话线程内完成，
     * 保证 Playwright / Browser / Context / Page 的创建线程与后续使用线程一致。
     */
    public static BrowserSession launch() {
        BrowserSession session = new BrowserSession();
        session.call("启动浏览器", () -> {
            // 复用本机 Chrome，禁止驱动自动下载浏览器内核（演示机网络受限时下载会失败）
            Map<String, String> driverEnv = new HashMap<>(System.getenv());
            driverEnv.put("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1");
            Playwright createdPlaywright = Playwright.create(new Playwright.CreateOptions().setEnv(driverEnv));
            try {
                Browser createdBrowser = createdPlaywright.chromium().launch(new BrowserType.LaunchOptions()
                        .setChannel("chrome")
                        .setHeadless(false)
                        .setArgs(List.of("--start-maximized")));
                // viewport=null：跟随真实窗口大小，避免页面因固定视口改变布局
                BrowserContext createdContext = createdBrowser.newContext(
                        new Browser.NewContextOptions().setViewportSize(null));
                session.playwright = createdPlaywright;
                session.browser = createdBrowser;
                session.context = createdContext;
                session.page = createdContext.newPage();
                return null;
            } catch (RuntimeException e) {
                createdPlaywright.close();
                throw e;
            }
        }, 120_000);
        return session;
    }

    /** 在会话线程执行页面操作（默认 60 秒超时） */
    public <T> T call(String action, Callable<T> task) {
        return call(action, task, DEFAULT_CALL_TIMEOUT_MS);
    }

    /**
     * 在会话线程执行页面操作。
     * - 会话线程内调用会直接执行，避免自己等待自己；
     * - 超时不代表目标操作已终止：会主动放弃该会话（关闭并回收），由调用方按失败处理；
     * - 会话已关闭时拒绝新的调用。
     */
    public <T> T call(String action, Callable<T> task, long timeoutMs) {
        if (closed) {
            throw new BusinessException(409, "浏览器会话已关闭，无法执行：" + action);
        }
        if (Thread.currentThread() == owner) {
            return invoke(action, task);
        }
        Future<T> future = thread.submit(() -> {
            // 会话线程首次执行时绑定所有者，后续同线程调用直接执行（重入）
            if (owner == null) {
                owner = Thread.currentThread();
            }
            activeCalls.incrementAndGet();
            try {
                return invoke(action, task);
            } finally {
                activeCalls.decrementAndGet();
            }
        });
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 超时仅代表未在预期时间内返回，目标操作可能仍在驱动侧执行，故整会话作废
            future.cancel(true);
            abandon(action);
            throw new BusinessException(409,
                    "浏览器操作超时（" + timeoutMs / 1000 + " 秒）：" + action + "，会话已强制关闭，请重新发起任务");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(409, "浏览器操作被中断：" + action);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(action + " 执行失败：" + (cause == null ? e.getMessage() : cause.getMessage()),
                    cause);
        }
    }

    /** Page 只能在会话线程内使用（通过 call 进入），外部不得持有后跨线程调用 */
    public Page getPage() {
        return page;
    }

    public boolean isAlive() {
        if (closed) {
            return false;
        }
        // 会话线程正在执行流程时无需再探测，直接视为存活，避免看门狗被长任务阻塞
        if (activeCalls.get() > 0) {
            return true;
        }
        try {
            return call("探测会话存活", () -> page != null && !page.isClosed() && browser != null && browser.isConnected(),
                    PROBE_TIMEOUT_MS);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public void touch() {
        this.lastActiveAt = System.currentTimeMillis();
    }

    public long idleMillis() {
        return System.currentTimeMillis() - lastActiveAt;
    }

    public Map<String, Object> getJobInfo() {
        return jobInfo;
    }

    public void setJobInfo(Map<String, Object> jobInfo) {
        this.jobInfo = jobInfo;
    }

    /** 关闭会话：幂等；会话线程内重入时直接关闭，其他线程投递到会话线程执行 */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (Thread.currentThread() == owner) {
            closeObjects();
            thread.shutdown();
            return;
        }
        Future<?> future = thread.submit(this::closeObjects);
        try {
            future.get(CLOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("RPA 会话关闭超时或异常，强制回收会话线程：session={}", sessionNo);
        } finally {
            thread.shutdownNow();
        }
    }

    /**
     * 放弃不可用的会话：超时后会话线程可能仍卡在驱动调用中，
     * 这里先拒绝新调用并中断线程，再由守护线程兜底释放浏览器资源（不阻塞调用方）。
     */
    private void abandon(String action) {
        closed = true;
        log.warn("RPA 会话操作超时，主动放弃：session={}，action={}", sessionNo, action);
        thread.shutdownNow();
        Thread cleanup = new Thread(this::closeObjects, "rpa-session-cleanup-" + sessionNo);
        cleanup.setDaemon(true);
        cleanup.start();
    }

    private void closeObjects() {
        closeQuietly(context);
        closeQuietly(browser);
        closeQuietly(playwright);
        context = null;
        browser = null;
        playwright = null;
        page = null;
    }

    private static <T> T invoke(String action, Callable<T> task) {
        try {
            return task.call();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(action + " 执行失败：" + e.getMessage(), e);
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 关闭失败不影响主流程
        }
    }
}