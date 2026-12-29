package com.agentcode.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

public class McpBackedTool implements ToolDefinition {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final McpServerConfig server;
  private final McpToolSummary tool;

  public McpBackedTool(McpServerConfig server, McpToolSummary tool) {
    this.server = server;
    this.tool = tool;
  }

  @Override
  public String name() {
    return "mcp_" + sanitize(server.name()) + "_" + sanitize(tool.name());
  }

  @Override
  public String description() {
    return "MCP " + server.name() + "/" + tool.name() + ": " + tool.description();
  }

  /** 动态工具是否声明只读。评估轮只放行该标记为真的 MCP 调用。 */
  public boolean readOnly() {
    return tool.readOnly();
  }

  @Override
  public boolean canRunInParallel(JsonNode input, ToolContext context) {
    return readOnly();
  }

  @Override
  public JsonNode inputSchema() {
    return tool.inputSchema() == null || tool.inputSchema().isMissingNode()
        ? MAPPER.createObjectNode().put("type", "object")
        : tool.inputSchema();
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) throws Exception {
    JsonNode result = McpService.withProtocolFallback(server, client -> client.callTool(tool.name(), input));
    return ToolResult.ok(formatResult(result));
  }

  private static String formatResult(JsonNode result) {
    JsonNode content = result.path("content");
    if (content.isArray()) {
      StringBuilder out = new StringBuilder();
      for (JsonNode block : content) {
        if ("text".equals(block.path("type").asText())) {
          out.append(block.path("text").asText()).append("\n");
        } else {
          out.append(block).append("\n");
        }
      }
      return out.toString().trim();
    }
    return result.toString();
  }

  private static String sanitize(String value) {
    return value.replaceAll("[^A-Za-z0-9_]+", "_").replaceAll("^_+|_+$", "");
  }
}
