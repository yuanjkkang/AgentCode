package com.agentcode.core;

import com.fasterxml.jackson.databind.JsonNode;

/** 模型请求的一次工具调用。 */
public record ToolCall(String id, String toolName, JsonNode input) {
}
