package com.team.resume.ai.demo;

import java.util.List;

import com.team.resume.ai.dto.Message;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * AI 体验页对话请求。无登录态，clientToken 由前端生成并保存在本地，仅用于限流。
 * 对话历史由前端持有并随请求传入，服务端不存储任何体验数据。
 */
public record DemoChatRequest(

        @NotBlank(message = "访客标识不能为空")
        @Size(max = 64, message = "访客标识过长")
        String clientToken,

        @NotBlank(message = "消息不能为空")
        @Size(max = 1000, message = "单条消息不能超过 1000 字")
        String message,

        @Size(max = 20, message = "对话历史过长")
        List<Message> history) {
}
