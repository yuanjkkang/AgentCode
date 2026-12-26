package com.agentcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

/** 一个可调用工具。Agent 循环按 {@link #name()} 查找。 */
public interface ToolDefinition {
  String name();

  String description();

  JsonNode inputSchema();

  ToolResult run(JsonNode input, ToolContext context) throws Exception;
}
