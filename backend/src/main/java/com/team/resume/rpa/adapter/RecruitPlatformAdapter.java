package com.team.resume.rpa.adapter;

import java.util.Map;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.FilePayload;

/**
 * 招聘平台适配器：不同平台页面结构差异全部隔离在实现类中。
 * 实现约束：
 * - 不保存用户账号密码，不读取/导出 Cookie；
 * - 遇到验证码、短信验证或风控提示时返回 BLOCKED 或抛出异常，绝不尝试绕过；
 * - 只有检测到明确的成功标识时 submit 才能返回 SUCCESS。
 */
public interface RecruitPlatformAdapter {

    /** 平台标识，如 BOSS_ZHIPIN */
    String platform();

    /** 岗位 URL 域名白名单校验，防止被诱导打开任意页面 */
    boolean urlAllowed(String jobUrl);

    /** 打开目标岗位页面（调用前 Page 已就绪） */
    void openJobPage(Page page, String jobUrl);

    /** 检测当前页面是否已登录 */
    boolean isLoggedIn(Page page);

    /** 读取页面上的岗位信息（公司、职位、薪资等），用于日志与前端展示 */
    Map<String, Object> readJobInfo(Page page);

    /** 填写用户已确认的投递信息（话术等） */
    void fillApplication(Page page, String applyMessage);

    /** 上传用户选择的简历版本文件 */
    void uploadResume(Page page, FilePayload resumeFile);

    /** 用户确认后执行提交并探测结果 */
    SubmitResult submit(Page page);
}
