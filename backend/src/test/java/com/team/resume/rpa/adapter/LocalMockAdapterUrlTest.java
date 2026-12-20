package com.team.resume.rpa.adapter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.team.resume.rpa.adapter.LocalMockAdapter;

/**
 * LOCAL_MOCK URL 白名单校验：只允许 http + localhost/127.0.0.1/[::1] + 5173 端口 + 固定路径。
 * 全部使用 URI 解析，禁止字符串包含式判断。
 */
class LocalMockAdapterUrlTest {

    private final LocalMockAdapter adapter = new LocalMockAdapter();

    @Test
    @DisplayName("固定模拟页地址与各合法主机写法均通过")
    void acceptsAllowedUrls() {
        assertTrue(adapter.urlAllowed(LocalMockAdapter.FIXED_JOB_URL));
        assertTrue(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/1"));
        assertTrue(adapter.urlAllowed("http://127.0.0.1:5173/mock-recruitment/job/1"));
        assertTrue(adapter.urlAllowed("http://[::1]:5173/mock-recruitment/job/1"));
        assertTrue(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/999"));
        assertTrue(adapter.urlAllowed("  http://LOCALHOST:5173/mock-recruitment/job/2  "));
    }

    @Test
    @DisplayName("拒绝 https 与其它协议")
    void rejectsNonHttpScheme() {
        assertFalse(adapter.urlAllowed("https://localhost:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("ftp://localhost:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("javascript:alert(1)"));
        assertFalse(adapter.urlAllowed("file:///mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("//localhost:5173/mock-recruitment/job/1"));
    }

    @Test
    @DisplayName("拒绝非 5173 端口")
    void rejectsOtherPorts() {
        assertFalse(adapter.urlAllowed("http://localhost:8080/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://localhost/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://127.0.0.1:3000/mock-recruitment/job/1"));
    }

    @Test
    @DisplayName("拒绝伪造域名与公网地址")
    void rejectsForgedHosts() {
        assertFalse(adapter.urlAllowed("http://localhost.evil.com:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://evil-localhost:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://127.0.0.1.evil.com:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://localhost:5173@evil.com/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://www.zhipin.com:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://192.168.1.10:5173/mock-recruitment/job/1"));
        assertFalse(adapter.urlAllowed("http://8.8.8.8:5173/mock-recruitment/job/1"));
    }

    @Test
    @DisplayName("拒绝 localhost 下的其它路径")
    void rejectsOtherPaths() {
        assertFalse(adapter.urlAllowed("http://localhost:5173/"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/abc"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/1/detail"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/1/../admin"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/api/rpa/tasks"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment/company/1"));
    }

    @Test
    @DisplayName("拒绝查询串、锚点与空值")
    void rejectsQueryFragmentAndBlank() {
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/1?x=1"));
        assertFalse(adapter.urlAllowed("http://localhost:5173/mock-recruitment/job/1#success"));
        assertFalse(adapter.urlAllowed(null));
        assertFalse(adapter.urlAllowed(""));
        assertFalse(adapter.urlAllowed("   "));
        assertFalse(adapter.urlAllowed("not-a-url"));
    }

    @Test
    @DisplayName("固定地址常量本身合法")
    void fixedUrlIsAllowed() {
        assertTrue(adapter.urlAllowed(LocalMockAdapter.FIXED_JOB_URL));
        assertTrue(LocalMockAdapter.FIXED_JOB_URL.startsWith("http://localhost:5173/mock-recruitment/job/"));
    }
}