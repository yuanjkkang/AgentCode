package com.agentcode.mcp;

import com.fasterxml.jackson.databind.JsonNode;

/** MCP 工具摘要。{@code readOnly} 来自 {@code annotations.readOnlyHint}，缺省为假。 */
public record McpToolSummary(
    String serverName,
    String name,
    String description,
    JsonNode inputSchema,
    boolean readOnly
) {
  public McpToolSummary(String serverName, String name, String description) {
    this(serverName, name, description, null, false);
  }

  public McpToolSummary(String serverName, String name, String description, JsonNode inputSchema) {
    this(serverName, name, description, inputSchema, false);
  }
}
