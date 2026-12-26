package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

public class AskUserTool implements ToolDefinition {
  @Override public String name() { return "ask_user"; }
  @Override public String description() { return "Ask the user a question and pause the current turn."; }
  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("question", JsonSchemas.stringProp("Question or message for the user"));
    return JsonSchemas.required(schema, "question");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    String question = JsonSchemas.text(input, "question", JsonSchemas.text(input, "message", ""));
    if (question.isBlank()) return ToolResult.error("question is required");
    if (context != null && context.headless()) {
      return ToolResult.error("当前是无头任务，无法向用户提问。请根据已有信息继续，或结束本轮。");
    }
    return ToolResult.awaitUser(question);
  }
}
