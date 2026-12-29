package com.agentcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

/** 一个可调用工具。Agent 循环按 {@link #name()} 查找。 */
public interface ToolDefinition {
  String name();

  String description();

  JsonNode inputSchema();

  ToolResult run(JsonNode input, ToolContext context) throws Exception;

  /** 是否可与同批相邻的只读调用同时执行。默认逐个执行，只有无副作用的工具才覆盖。 */
  default boolean canRunInParallel(JsonNode input, ToolContext context) {
    return false;
  }
}
