package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.delivery.DeliveryController;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

/**
 * 提交当前阶段文档，等待用户确认正式稿。
 *
 * <p>本工具只校验并返回说明。确认界面由 {@code AgentLoop} 打开，不能使用 {@code awaitUser}。
 */
public final class PresentDeliveryDocTool implements ToolDefinition {
  @Override public String name() { return "present_delivery_doc"; }

  @Override public String description() {
    return "Submit the current delivery document for user confirmation as the official draft.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    schema.putObject("properties");
    return schema;
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    DeliveryController controller = context == null ? null : context.deliveryController();
    if (controller == null) return ToolResult.error("当前没有交付控制器。");
    String message = controller.presentDocument();
    return "文档已提交确认。".equals(message) ? ToolResult.ok(message) : ToolResult.error(message);
  }
}
