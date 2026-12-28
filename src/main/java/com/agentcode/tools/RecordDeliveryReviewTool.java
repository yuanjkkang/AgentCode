package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.delivery.DeliveryController;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

/** 记录当前阶段评审的必须改、应该改数量。提交确认前必须先记录且两类都为 0。 */
public final class RecordDeliveryReviewTool implements ToolDefinition {
  @Override public String name() { return "record_delivery_review"; }

  @Override public String description() {
    return "Record the current delivery document review counts for must-fix and should-fix items.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("mustFix", JsonSchemas.integerProp("Number of must-fix items"));
    props.set("shouldFix", JsonSchemas.integerProp("Number of should-fix items"));
    return JsonSchemas.required(schema, "mustFix", "shouldFix");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    DeliveryController controller = context == null ? null : context.deliveryController();
    if (controller == null) return ToolResult.error("当前没有交付控制器。");
    int mustFix = input == null ? 0 : input.path("mustFix").asInt(0);
    int shouldFix = input == null ? 0 : input.path("shouldFix").asInt(0);
    String message = controller.recordReview(mustFix, shouldFix);
    return message.startsWith("已记录") ? ToolResult.ok(message) : ToolResult.error(message);
  }
}
