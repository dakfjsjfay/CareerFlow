package com.team.resume.ai.demo;

import java.util.ArrayList;
import java.util.List;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team.resume.ai.AIService;
import com.team.resume.ai.dto.ChatExtractionResult;
import com.team.resume.ai.dto.Message;
import com.team.resume.common.BusinessException;
import com.team.resume.common.Result;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * 公开 AI 体验接口（docs/api.md §18）：
 * POST /api/ai-demo/chat  免登录演示对话，返回回复 + 结构化抽取结果。
 * 隔离原则：不读写任何用户档案 / 简历 / 投递数据，对话历史由前端持有，
 * 服务端仅做限流与透传给统一 AI 模块。
 */
@RestController
@RequestMapping("/api/ai-demo")
public class DemoController {

    private static final int MAX_HISTORY = 20;
    private static final int MAX_MESSAGE_LENGTH = 1000;

    private final AIService aiService;
    private final DemoRateLimiter rateLimiter;

    public DemoController(AIService aiService, DemoRateLimiter rateLimiter) {
        this.aiService = aiService;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/chat")
    public Result<DemoChatResponse> chat(@Valid @RequestBody DemoChatRequest request,
                                         HttpServletRequest http) {
        rateLimiter.check(clientIp(http), request.clientToken().trim());
        List<Message> history = sanitizeHistory(request.history());
        ChatExtractionResult result = aiService.chat(history, request.message().trim());
        return Result.ok(new DemoChatResponse(result.reply(), result.extractedInfo()));
    }

    /** 只保留 user / assistant 角色的历史，防止注入 system 指令 */
    private static List<Message> sanitizeHistory(List<Message> history) {
        List<Message> safe = new ArrayList<>();
        if (history == null) {
            return safe;
        }
        for (Message message : history) {
            if (safe.size() >= MAX_HISTORY) {
                break;
            }
            if (message == null || message.content() == null) {
                continue;
            }
            String role = message.role();
            if (!"user".equals(role) && !"assistant".equals(role)) {
                continue;
            }
            String content = message.content();
            if (content.length() > MAX_MESSAGE_LENGTH) {
                throw new BusinessException(400, "历史消息存在超长内容");
            }
            safe.add(new Message(role, content));
        }
        return safe;
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
