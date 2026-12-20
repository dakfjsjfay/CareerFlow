package com.team.resume.rpa.adapter;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.microsoft.playwright.FileChooser;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.WaitUntilState;

/**
 * BOSS 直聘（zhipin.com）平台适配器。
 *
 * 说明：BOSS 的投递以「立即沟通 → 聊天窗口发消息 + 发简历附件」为主流程，
 * 页面结构可能随平台改版变化，选择器集中在 SELECTOR_* 常量中便于调整。
 * 所有操作只做「打开页面 / 填内容 / 等用户确认」，遇到验证码或风控一律报 BLOCKED，绝不绕过。
 */
@Component
public class BossZhipinAdapter implements RecruitPlatformAdapter {

    private static final Logger log = LoggerFactory.getLogger(BossZhipinAdapter.class);

    private static final String PLATFORM = "BOSS_ZHIPIN";
    private static final String ALLOWED_HOST_SUFFIX = "zhipin.com";

    /** 未登录标识：顶部「登录/注册」入口 */
    private static final String SELECTOR_LOGIN_ENTRY =
            ".user-nav a[ka='header-login'], .user-nav a:has-text('登录'), .btn-sign-switch";
    /** 已登录标识：顶部用户头像 */
    private static final String SELECTOR_AVATAR =
            ".user-nav .figure img, .user-nav .nav-figure img, .user-nav img.avatar";

    private static final String SELECTOR_CHAT_ENTRY =
            ".job-banner .btn-startchat, .op-btn .btn-startchat, a.btn:has-text('立即沟通'), a.btn:has-text('继续沟通')";
    private static final String SELECTOR_CHAT_INPUT =
            ".chat-editor .chat-input, .chat-input[contenteditable='true'], textarea[placeholder*='输入']";
    private static final String SELECTOR_CHAT_SEND =
            ".chat-editor .btn-send, .chat-op .btn-send, button:has-text('发送'), .btn-send:has-text('发送')";
    private static final String SELECTOR_CHAT_ATTACHMENT =
            ".chat-editor .icon-file, .chat-op .icon-file, [ka='chat-upload-file'], .chat-editor [class*='file']";
    private static final String SELECTOR_SELF_MESSAGE =
            ".chat-conversation .item-self, .chat-record .item-self, .message-item.item-self";
    /** 验证码 / 风控特征 */
    private static final String SELECTOR_CAPTCHA =
            ".geetest_panel, .geetest_holder, .nc-container, [class*='captcha'], "
                    + "div:has-text('安全验证'), div:has-text('滑动验证')";

    private static final int NAVIGATE_TIMEOUT_MS = 30_000;
    private static final int CHAT_OPEN_TIMEOUT_MS = 15_000;

    @Override
    public String platform() {
        return PLATFORM;
    }

    @Override
    public boolean urlAllowed(String jobUrl) {
        if (jobUrl == null || jobUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(jobUrl.trim());
            String host = uri.getHost();
            return host != null && (host.equals(ALLOWED_HOST_SUFFIX)
                    || host.endsWith("." + ALLOWED_HOST_SUFFIX));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public void openJobPage(Page page, String jobUrl) {
        page.navigate(jobUrl, new Page.NavigateOptions()
                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                .setTimeout(NAVIGATE_TIMEOUT_MS));
    }

    @Override
    public boolean isLoggedIn(Page page) {
        try {
            if (page.locator(SELECTOR_AVATAR).first().isVisible()) {
                return true;
            }
            return !page.locator(SELECTOR_LOGIN_ENTRY).first().isVisible();
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public Map<String, Object> readJobInfo(Page page) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("position", firstText(page,
                ".job-banner .name h1", ".job-primary .name h1", ".name h1"));
        info.put("salary", firstText(page,
                ".job-banner .salary", ".job-primary .salary", ".salary"));
        info.put("company", firstText(page,
                ".sider-company .name", ".company-info .name", ".job-company .name"));
        info.put("city", firstText(page,
                ".job-banner .job-primary .text-city", ".job-primary .text-city", ".text-city"));
        info.put("url", page.url());
        info.values().removeIf(value -> value == null || value.toString().isBlank());
        return info;
    }

    @Override
    public void fillApplication(Page page, String applyMessage) {
        Locator chatEntry = page.locator(SELECTOR_CHAT_ENTRY).first();
        if (!visible(chatEntry)) {
            throw new IllegalStateException("未找到「立即沟通」按钮，岗位可能已下线或页面结构变化");
        }
        chatEntry.click();
        Locator input = page.locator(SELECTOR_CHAT_INPUT).first();
        input.waitFor(new Locator.WaitForOptions().setTimeout(CHAT_OPEN_TIMEOUT_MS));
        if (applyMessage == null || applyMessage.isBlank()) {
            return;
        }
        input.click();
        // BOSS 聊天输入框为 contenteditable，逐字输入保证编辑器内部状态同步
        input.pressSequentially(applyMessage, new Locator.PressSequentiallyOptions().setDelay(15));
    }

    @Override
    public void uploadResume(Page page, FilePayload resumeFile) {
        Locator attachment = page.locator(SELECTOR_CHAT_ATTACHMENT).first();
        if (!visible(attachment)) {
            throw new IllegalStateException("未找到简历附件上传入口，请取消任务后手动投递");
        }
        FileChooser chooser = page.waitForFileChooser(attachment::click);
        chooser.setFiles(resumeFile);
    }

    @Override
    public SubmitResult submit(Page page) {
        if (page.locator(SELECTOR_CAPTCHA).first().isVisible()) {
            return SubmitResult.BLOCKED;
        }
        Locator send = page.locator(SELECTOR_CHAT_SEND).first();
        if (!visible(send)) {
            log.warn("BOSS 页面未找到发送按钮");
            return SubmitResult.UNKNOWN;
        }
        send.click();
        page.waitForTimeout(1500);
        if (page.locator(SELECTOR_CAPTCHA).first().isVisible()) {
            return SubmitResult.BLOCKED;
        }
        // 成功标识：消息列表中出现自己刚发出的消息
        return page.locator(SELECTOR_SELF_MESSAGE).last().isVisible()
                ? SubmitResult.SUCCESS
                : SubmitResult.UNKNOWN;
    }

    private static boolean visible(Locator locator) {
        try {
            return locator.isVisible();
        } catch (Exception e) {
            return false;
        }
    }

    private static String firstText(Page page, String... selectors) {
        for (String selector : selectors) {
            try {
                Locator locator = page.locator(selector).first();
                if (locator.count() > 0) {
                    String text = locator.textContent();
                    if (text != null && !text.isBlank()) {
                        return text.trim();
                    }
                }
            } catch (Exception ignored) {
                // 尝试下一个选择器
            }
        }
        return null;
    }
}
