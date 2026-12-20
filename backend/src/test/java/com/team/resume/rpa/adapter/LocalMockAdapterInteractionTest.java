package com.team.resume.rpa.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.FilePayload;

import com.team.resume.rpa.adapter.LocalMockAdapter;

/**
 * LOCAL_MOCK 适配器页面交互单测（Mockito 模拟 Playwright Page/Locator，不启动真实浏览器）：
 * 话术填写回读、简历上传临时文件、提交前置检查与成功标识判定。
 */
class LocalMockAdapterInteractionTest {

    private static final String PAGE = "[data-mock-page='job-detail']";
    private static final String MESSAGE = "[data-mock-message]";
    private static final String RESUME_INPUT = "[data-mock-resume]";
    private static final String FILE = "[data-mock-file]";
    private static final String SUBMIT = "[data-mock-submit]";
    private static final String SUCCESS = "[data-mock-success]";
    private static final String COMPANY = "[data-mock-company]";

    private final LocalMockAdapter adapter = new LocalMockAdapter();
    private final Map<String, Locator> locators = new HashMap<>();
    private Page page;

    @BeforeEach
    void setUp() {
        locators.clear();
        page = mock(Page.class);
        when(page.locator(anyString())).thenAnswer(invocation -> locator(invocation.getArgument(0)));
        when(page.url()).thenReturn(LocalMockAdapter.FIXED_JOB_URL);
    }

    /** 默认：元素存在且可见（各用例按需覆盖） */
    private Locator locator(String selector) {
        return locators.computeIfAbsent(selector, key -> {
            Locator locator = mock(Locator.class);
            when(locator.first()).thenReturn(locator);
            when(locator.count()).thenReturn(1);
            try {
                when(locator.isVisible()).thenReturn(true);
            } catch (RuntimeException ignored) {
                // isVisible 声明无受检异常，忽略桩异常
            }
            return locator;
        });
    }

    private void hidden(String selector) {
        when(locator(selector).isVisible()).thenReturn(false);
    }

    @Test
    @DisplayName("填写话术：写入并回读一致时通过")
    void fillApplicationWritesAndVerifies() {
        when(locator(MESSAGE).inputValue()).thenReturn("您好，我希望应聘该岗位");

        adapter.fillApplication(page, "您好，我希望应聘该岗位");

        verify(locator(MESSAGE)).fill("您好，我希望应聘该岗位");
    }

    @Test
    @DisplayName("填写话术：回读不一致时抛出明确异常")
    void fillApplicationFailsWhenReadBackMismatch() {
        when(locator(MESSAGE).inputValue()).thenReturn("被截断的内容");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> adapter.fillApplication(page, "完整的话术内容"));

        assertTrue(error.getMessage().contains("回读校验失败"), error.getMessage());
    }

    @Test
    @DisplayName("填写话术：空话术直接拒绝")
    void fillApplicationRejectsBlankMessage() {
        assertThrows(IllegalStateException.class, () -> adapter.fillApplication(page, "  "));
        verify(locator(MESSAGE), never()).fill(anyString());
    }

    @Test
    @DisplayName("上传简历：写临时文件 → setInputFiles(Path) → 校验页面回显 → 删除临时文件")
    void uploadResumeWritesTempFileAndCleansUp() {
        when(locator(FILE).textContent()).thenReturn("张三-v1.pdf");
        FilePayload payload = new FilePayload("张三-v1.pdf", "application/pdf",
                "%PDF-1.4 mock".getBytes(StandardCharsets.US_ASCII));

        adapter.uploadResume(page, payload);

        ArgumentCaptor<Path> captor = ArgumentCaptor.forClass(Path.class);
        verify(locator(RESUME_INPUT)).setInputFiles(captor.capture());
        Path uploaded = captor.getValue();
        assertNotNull(uploaded);
        assertFalse(Files.exists(uploaded), "临时文件必须在 finally 中删除");
    }

    @Test
    @DisplayName("上传简历：页面未回显文件名时判定失败")
    void uploadResumeFailsWhenPageDoesNotEchoFile() {
        when(locator(FILE).textContent()).thenReturn(null);
        FilePayload payload = new FilePayload("resume.pdf", "application/pdf",
                "%PDF-1.4 mock".getBytes(StandardCharsets.US_ASCII));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> adapter.uploadResume(page, payload));
        assertTrue(error.getMessage().contains("上传校验"), error.getMessage());
    }

    @Test
    @DisplayName("提交：话术为空时拒绝点击")
    void submitRejectsBlankMessage() {
        when(locator(MESSAGE).inputValue()).thenReturn("");

        assertEquals(SubmitResult.UNKNOWN, adapter.submit(page));
        verify(locator(SUBMIT), never()).click();
    }

    @Test
    @DisplayName("提交：未上传简历时拒绝点击")
    void submitRejectsMissingResume() {
        when(locator(MESSAGE).inputValue()).thenReturn("话术");
        hidden(FILE);

        assertEquals(SubmitResult.UNKNOWN, adapter.submit(page));
        verify(locator(SUBMIT), never()).click();
    }

    @Test
    @DisplayName("提交：页面不是模拟岗位页时拒绝点击")
    void submitRejectsWrongPage() {
        hidden(PAGE);

        assertEquals(SubmitResult.UNKNOWN, adapter.submit(page));
        verify(locator(SUBMIT), never()).click();
    }

    @Test
    @DisplayName("提交：前置条件齐全且出现成功标识才返回 SUCCESS")
    void submitReturnsSuccessOnlyWithMarker() {
        when(locator(MESSAGE).inputValue()).thenReturn("话术");
        when(locator(FILE).textContent()).thenReturn("resume.pdf");
        when(locator(SUCCESS).isVisible()).thenReturn(true);

        assertEquals(SubmitResult.SUCCESS, adapter.submit(page));
        verify(locator(SUBMIT), times(1)).click();
    }

    @Test
    @DisplayName("登录检测：出现 data-mock-page 即视为已登录")
    void isLoggedInDetectsMockPage() {
        assertTrue(adapter.isLoggedIn(page));
        hidden(PAGE);
        assertFalse(adapter.isLoggedIn(page));
    }

    @Test
    @DisplayName("岗位信息读取：读取 data-mock-* 文本")
    void readJobInfoReadsMockAttributes() {
        when(locator(COMPANY).textContent()).thenReturn(" 云帆科技（模拟企业） ");

        Map<String, Object> info = adapter.readJobInfo(page);

        assertEquals("云帆科技（模拟企业）", info.get("company"));
        assertEquals(LocalMockAdapter.FIXED_JOB_URL, info.get("url"));
    }

    @Test
    @DisplayName("打开页面：非法地址在导航前被拒绝")
    void openJobPageRejectsUnlistedUrl() {
        AtomicReference<String> navigated = new AtomicReference<>();
        Page spyPage = mock(Page.class);
        when(spyPage.navigate(anyString(), org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            navigated.set(invocation.getArgument(0));
            return null;
        });

        assertThrows(IllegalStateException.class,
                () -> adapter.openJobPage(spyPage, "http://localhost.evil.com:5173/mock-recruitment/job/1"));
        assertNull(navigated.get());
    }
}