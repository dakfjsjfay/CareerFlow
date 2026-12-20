package com.team.resume.ai.demo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * AI 体验页对话响应：自然语言回复 + 本轮抽取出的结构化候选信息（不落库，仅展示）。
 */
public record DemoChatResponse(String reply, JsonNode extracted) {
}
