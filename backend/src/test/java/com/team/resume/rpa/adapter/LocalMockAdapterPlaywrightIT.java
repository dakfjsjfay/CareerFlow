package com.team.resume.rpa.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.FilePayload;
import com.team.resume.rpa.browser.BrowserSession;

/**
 * LOCAL_MOCK 真实浏览器验证（需要先启动前端：cd frontend && npm run dev）。
 * 默认不参与 mvn test，设置环境变量 RPA_MOCK_IT=true 才执行。
 */
@EnabledIfEnvironmentVariable(named = "RPA_MOCK_IT", matches = "true")
class LocalMockAdapterPlaywrightIT {

    private static final String EVIDENCE_DIR = "target/rpa-mock-it";

    @Test
    @DisplayName("真实 Playwright：打开模拟页 → 登录检测 → 填写回读 → 上传简历 → 提交成功标识")
    void fullMockFlow() throws Exception {
        LocalMockAdapter adapter = new LocalMockAdapter();
        Path evidenceDir = Path.of(EVIDENCE_DIR);
        Files.createDirectories(evidenceDir);

        try (BrowserSession session = BrowserSession.launch()) {
            session.call("LOCAL_MOCK 全流程验证", () -> {
                Page page = session.getPage();

                adapter.openJobPage(page, LocalMockAdapter.FIXED_JOB_URL);
                System.out.println("[IT] 页面地址 = " + page.url());
                assertTrue(adapter.isLoggedIn(page), "模拟岗位页应直接视为已登录");

                Map<String, Object> info = adapter.readJobInfo(page);
                System.out.println("[IT] 岗位信息 = " + info);
                assertFalse(info.isEmpty(), "应能读取到模拟岗位信息");
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(evidenceDir.resolve("01-job-detail.png")));

                String message = "您好，我是应届毕业生，熟悉 Vue3 与 TypeScript，希望应聘贵司前端开发工程师岗位。";
                adapter.fillApplication(page, message);
                assertEquals(message, page.locator("[data-mock-message]").first().inputValue());
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(evidenceDir.resolve("02-filled-message.png")));

                FilePayload payload = new FilePayload("测试简历-v1.pdf", "application/pdf",
                        mockPdfBytes());
                adapter.uploadResume(page, payload);
                String shownFile = page.locator("[data-mock-file]").first().textContent();
                System.out.println("[IT] 页面回显文件 = " + shownFile);
                assertTrue(shownFile != null && shownFile.contains("测试简历-v1.pdf"));
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(evidenceDir.resolve("03-resume-uploaded.png")));

                assertEquals(SubmitResult.SUCCESS, adapter.submit(page));
                assertTrue(page.locator("[data-mock-success]").first().isVisible(),
                        "提交后应出现成功标识");
                page.screenshot(new Page.ScreenshotOptions()
                        .setPath(evidenceDir.resolve("04-submitted.png")));
                return null;
            }, 180_000);
        }
        System.out.println("[IT] 截图目录 = " + evidenceDir.toAbsolutePath());
    }

    @Test
    @DisplayName("真实 Playwright：未上传简历时提交被拒绝（无成功标识）")
    void submitRejectedWithoutResume() throws Exception {
        LocalMockAdapter adapter = new LocalMockAdapter();
        try (BrowserSession session = BrowserSession.launch()) {
            session.call("LOCAL_MOCK 缺少简历场景", () -> {
                Page page = session.getPage();
                adapter.openJobPage(page, LocalMockAdapter.FIXED_JOB_URL);
                adapter.fillApplication(page, "只填话术，不上传简历");
                assertEquals(SubmitResult.UNKNOWN, adapter.submit(page));
                assertFalse(page.locator("[data-mock-success]").first().isVisible());
                return null;
            }, 120_000);
        }
    }

    private static byte[] mockPdfBytes() {
        String pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n"
                + "2 0 obj<</Type/Pages/Count 0/Kids[]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF";
        return pdf.getBytes(StandardCharsets.US_ASCII);
    }
}