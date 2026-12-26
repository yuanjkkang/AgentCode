package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

/**
 * 计划模式下提交计划全文。
 *
 * <p>本工具只校验参数并返回 {@code planText}。确认界面由 {@code AgentLoop} 打开，
 * 不能使用 {@code awaitUser}，否则确认后无法继续本轮。
 */
public final class PresentPlanTool implements ToolDefinition {
  @Override public String name() { return "present_plan"; }

  @Override public String description() {
    return "Submit the plan for user confirmation. Include what to change, how, and the risks.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("planText", JsonSchemas.stringProp("Full plan text: what to change, how, and risks"));
    return JsonSchemas.required(schema, "planText");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    ModeController mode = context == null ? null : context.modeController();
    if (mode == null || mode.current() != AgentMode.PLAN) {
      return ToolResult.error("当前不在计划模式，不能提交计划。");
    }
    String planText = JsonSchemas.text(input, "planText", "");
    if (planText.isBlank()) return ToolResult.error("planText is required");
    return ToolResult.ok(planText);
  }
}
