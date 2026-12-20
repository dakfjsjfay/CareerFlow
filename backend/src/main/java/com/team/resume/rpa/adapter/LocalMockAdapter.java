package com.team.resume.rpa.adapter;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.WaitUntilState;

/**
 * LOCAL_MOCK 本地模拟招聘平台适配器。
 *
 * 用途：为决赛演示提供可重复、可验证的完整投递闭环（打开本地页面 → 填写话术 → 上传简历 →
 * 用户确认 → 页面出现明确成功标识）。它只操作本机 5173 端口上的模拟页面，
 * 不代表任何真实招聘平台的投递结果，也不得对外描述为真实平台投递成功。
 *
 * 安全约束：
 * - URL 严格白名单：http + localhost/127.0.0.1/[::1] + 端口 5173 + 路径 /mock-recruitment/job/{数字}，
 *   拒绝 https、其它端口、伪造域名（localhost.evil.com）、userinfo 欺骗、公网地址、查询串与锚点；
 * - 简历内容来自真实简历版本导出的 PDF 字节，仅写入临时文件供页面选择，上传后立即删除；
 * - 全部选择器基于 data-mock-* 稳定属性，不依赖样式类名。
 */
@Component
public class LocalMockAdapter implements RecruitPlatformAdapter {

    private static final Logger log = LoggerFactory.getLogger(LocalMockAdapter.class);

    public static final String PLATFORM = "LOCAL_MOCK";
    /** 固定模拟岗位页（演示统一入口，不接受用户自定义地址） */
    public static final String FIXED_JOB_URL = "http://localhost:5173/mock-recruitment/job/1";

    private static final int MOCK_PORT = 5173;
    private static final Set<String> ALLOWED_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Pattern JOB_PATH = Pattern.compile("^/mock-recruitment/job/\\d+$");

    private static final String SELECTOR_PAGE = "[data-mock-page='job-detail']";
    private static final String SELECTOR_COMPANY = "[data-mock-company]";
    private static final String SELECTOR_POSITION = "[data-mock-position]";
    private static final String SELECTOR_SALARY = "[data-mock-salary]";
    private static final String SELECTOR_CITY = "[data-mock-city]";
    private static final String SELECTOR_MESSAGE = "[data-mock-message]";
    private static final String SELECTOR_RESUME_INPUT = "[data-mock-resume]";
    private static final String SELECTOR_FILE = "[data-mock-file]";
    private static final String SELECTOR_SUBMIT = "[data-mock-submit]";
    private static final String SELECTOR_SUCCESS = "[data-mock-success]";

    private static final int NAVIGATE_TIMEOUT_MS = 30_000;
    private static final int ELEMENT_TIMEOUT_MS = 10_000;
    /** 上传后等待页面回显文件名的轮询参数 */
    private static final long UPLOAD_VERIFY_TIMEOUT_MS = 5_000;
    private static final long POLL_INTERVAL_MS = 100;
    private static final long SUCCESS_TIMEOUT_MS = 10_000;

    @Override
    public String platform() {
        return PLATFORM;
    }

    /**
     * URL 白名单：逐项校验 scheme / host / port / path，并用 URI 解析而非字符串包含，
     * 避免 localhost.evil.com、http://localhost:5173@evil.com 之类的伪造。
     */
    @Override
    public boolean urlAllowed(String jobUrl) {
        if (jobUrl == null || jobUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(jobUrl.trim());
            if (!"http".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (uri.getUserInfo() != null) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || !ALLOWED_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
                return false;
            }
            if (uri.getPort() != MOCK_PORT) {
                return false;
            }
            if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return false;
            }
            String path = uri.getPath();
            return path != null && JOB_PATH.matcher(path).matches();
        } catch (URISyntaxException | IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public void openJobPage(Page page, String jobUrl) {
        if (!urlAllowed(jobUrl)) {
            throw new IllegalStateException("模拟招聘页地址不在白名单内：" + jobUrl);
        }
        page.navigate(jobUrl, new Page.NavigateOptions()
                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                .setTimeout(NAVIGATE_TIMEOUT_MS));
    }

    /** 模拟页面不涉及登录：出现岗位详情页根节点即视为可投递 */
    @Override
    public boolean isLoggedIn(Page page) {
        return visible(page, SELECTOR_PAGE);
    }

    @Override
    public Map<String, Object> readJobInfo(Page page) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("company", text(page, SELECTOR_COMPANY));
        info.put("position", text(page, SELECTOR_POSITION));
        info.put("salary", text(page, SELECTOR_SALARY));
        info.put("city", text(page, SELECTOR_CITY));
        info.put("url", page.url());
        info.values().removeIf(value -> value == null || value.toString().isBlank());
        return info;
    }

    /** 填写话术并回读校验：页面值与目标值不一致时视为填写失败 */
    @Override
    public void fillApplication(Page page, String applyMessage) {
        if (applyMessage == null || applyMessage.isBlank()) {
            throw new IllegalStateException("投递话术为空，无法自动填写");
        }
        Locator input = page.locator(SELECTOR_MESSAGE).first();
        input.waitFor(new Locator.WaitForOptions().setTimeout(ELEMENT_TIMEOUT_MS));
        input.fill(applyMessage);
        String actual = input.inputValue();
        if (!applyMessage.equals(actual)) {
            throw new IllegalStateException("投递话术回读校验失败：期望 " + applyMessage.length()
                    + " 字，页面实际 " + (actual == null ? 0 : actual.length()) + " 字");
        }
        log.info("LOCAL_MOCK 话术填写并回读校验通过，共 {} 字", actual.length());
    }

    /**
     * 上传简历：把真实 PDF 字节写入临时文件 → setInputFiles(Path) → 校验页面已回显文件名 → 删除临时文件。
     */
    @Override
    public void uploadResume(Page page, FilePayload resumeFile) {
        if (resumeFile == null || resumeFile.buffer == null || resumeFile.buffer.length == 0) {
            throw new IllegalStateException("简历文件内容为空，无法上传");
        }
        Locator input = page.locator(SELECTOR_RESUME_INPUT).first();
        if (input.count() == 0) {
            throw new IllegalStateException("模拟招聘页未找到简历上传入口");
        }
        Path tempDir = null;
        Path tempFile = null;
        try {
            // 用独立临时目录 + 原文件名：Playwright 上传的是磁盘文件本身，页面回显的就是该文件名
            tempDir = Files.createTempDirectory("careerflow-mock-resume-");
            tempFile = tempDir.resolve(safeFileName(resumeFile.name));
            Files.write(tempFile, resumeFile.buffer);
            input.setInputFiles(tempFile);
            verifyUploaded(page, safeFileName(resumeFile.name));
            log.info("LOCAL_MOCK 简历上传成功：{}（{} 字节）", resumeFile.name, resumeFile.buffer.length);
        } catch (IOException e) {
            throw new IllegalStateException("简历临时文件写入失败：" + e.getMessage(), e);
        } finally {
            deleteQuietly(tempFile);
            deleteQuietly(tempDir);
        }
    }

    /** 临时文件名安全化：去掉路径分隔符等非法字符，保证 .pdf 后缀 */
    static String safeFileName(String fileName) {
        String base = fileName == null ? "" : fileName.trim();
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (base.isBlank()) {
            base = "resume.pdf";
        }
        if (!base.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            base = base + ".pdf";
        }
        return base.length() > 120 ? base.substring(base.length() - 120) : base;
    }

    /**
     * 模拟提交：四项前置检查（页面正确 / 话术已填 / 简历已选 / 按钮存在）全部通过才点击，
     * 只有出现 [data-mock-success] 才返回 SUCCESS，其余一律 UNKNOWN，绝不误判成功。
     */
    @Override
    public SubmitResult submit(Page page) {
        if (!visible(page, SELECTOR_PAGE)) {
            log.warn("LOCAL_MOCK 当前页面不是模拟岗位详情页，拒绝提交");
            return SubmitResult.UNKNOWN;
        }
        String message = inputValue(page, SELECTOR_MESSAGE);
        if (message == null || message.isBlank()) {
            log.warn("LOCAL_MOCK 投递话术为空，拒绝提交");
            return SubmitResult.UNKNOWN;
        }
        if (!visible(page, SELECTOR_FILE)) {
            log.warn("LOCAL_MOCK 尚未上传简历，拒绝提交");
            return SubmitResult.UNKNOWN;
        }
        Locator button = page.locator(SELECTOR_SUBMIT).first();
        if (!visible(page, SELECTOR_SUBMIT)) {
            log.warn("LOCAL_MOCK 未找到投递按钮，拒绝提交");
            return SubmitResult.UNKNOWN;
        }
        button.click();
        boolean success = waitVisible(page, SELECTOR_SUCCESS, SUCCESS_TIMEOUT_MS);
        if (!success) {
            log.warn("LOCAL_MOCK 点击投递后未出现成功标识，结果未知");
            return SubmitResult.UNKNOWN;
        }
        return SubmitResult.SUCCESS;
    }

    /** 校验页面确实接收到了文件（等待文件名回显） */
    private void verifyUploaded(Page page, String fileName) {
        long deadline = System.currentTimeMillis() + UPLOAD_VERIFY_TIMEOUT_MS;
        String expected = fileName == null ? "" : fileName;
        while (System.currentTimeMillis() < deadline) {
            String shown = inputValueOfText(page, SELECTOR_FILE);
            if (shown != null && (expected.isEmpty() || shown.contains(expected))) {
                return;
            }
            if (shown != null && !shown.isBlank()) {
                // 页面已回显文件名但内容不符，直接判定失败，不再等待
                throw new IllegalStateException("简历上传校验失败：页面显示「" + shown + "」，期望「" + expected + "」");
            }
            sleep();
        }
        throw new IllegalStateException("简历上传校验超时：页面未回显上传文件");
    }

    private static boolean waitVisible(Page page, String selector, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (visible(page, selector)) {
                return true;
            }
            sleep();
        }
        return false;
    }

    private static void sleep() {
        try {
            Thread.sleep(POLL_INTERVAL_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待模拟页面响应被中断", e);
        }
    }

    private static boolean visible(Page page, String selector) {
        try {
            Locator locator = page.locator(selector).first();
            return locator.count() > 0 && locator.isVisible();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String text(Page page, String selector) {
        try {
            Locator locator = page.locator(selector).first();
            if (locator.count() == 0) {
                return null;
            }
            String value = locator.textContent();
            return value == null || value.isBlank() ? null : value.trim();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String inputValue(Page page, String selector) {
        try {
            Locator locator = page.locator(selector).first();
            if (locator.count() == 0) {
                return null;
            }
            return locator.inputValue();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String inputValueOfText(Page page, String selector) {
        return text(page, selector);
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("RPA 临时简历文件删除失败：{}，原因={}", path, e.getMessage());
        }
    }
}