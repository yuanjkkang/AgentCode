package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

public record PlaceholderTool(String name, String description) implements ToolDefinition {
  @Override public JsonNode inputSchema() { return JsonSchemas.emptySchema(); }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    return ToolResult.error(name + " is planned for the Java port but not implemented yet.");
  }
}
