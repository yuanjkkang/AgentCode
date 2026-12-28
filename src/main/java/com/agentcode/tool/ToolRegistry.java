package com.agentcode.tool;

import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ToolAccessPolicy;
import com.agentcode.mode.TurnIntent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent 循环和斜杠快捷命令使用的名称到工具注册表。
 * 同名工具以先注册的为准，后到的重复项会被忽略。
 */
public class ToolRegistry {
  private final Map<String, ToolDefinition> tools = new LinkedHashMap<>();

  public ToolRegistry(List<ToolDefinition> definitions) {
    addTools(definitions);
  }

  public void addTools(List<ToolDefinition> definitions) {
    for (ToolDefinition definition : definitions) {
      tools.putIfAbsent(definition.name(), definition);
    }
  }

  public List<ToolDefinition> list() {
    return Collections.unmodifiableList(new ArrayList<>(tools.values()));
  }

  public ToolDefinition find(String name) {
    return tools.get(name);
  }

  public ToolResult execute(String toolName, com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    ToolDefinition tool = find(toolName);
    if (tool == null) {
      return ToolResult.error("Unknown tool: " + toolName);
    }
    AgentMode mode = context == null || context.modeController() == null
        ? null
        : context.modeController().current();
    TurnIntent intent = context == null || context.turnIntent() == null
        ? TurnIntent.WORK
        : context.turnIntent();
    if (!ToolAccessPolicy.allows(mode, intent, toolName, false)) {
      return ToolResult.error(ToolAccessPolicy.denialMessage(
          mode, intent, toolName, describeDeniedAction(toolName)));
    }
    String deliveryDenial = com.agentcode.delivery.DeliveryWritePolicy.denyTool(context, toolName, false);
    if (deliveryDenial != null) return ToolResult.error(deliveryDenial);
    try {
      return tool.run(input, context);
    } catch (Exception error) {
      return ToolResult.error(error.getMessage() == null ? error.toString() : error.getMessage());
    }
  }

  private static String describeDeniedAction(String toolName) {
    if (toolName == null) return "执行该操作";
    return switch (toolName) {
      case "write_file", "edit_file", "patch_file", "modify_file" -> "改文件";
      case "run_command", "background_tasks" -> "跑命令";
      case "undo", "undo_all" -> "撤销改动";
      case "checkpoint_restore" -> "恢复检查点";
      case "save_memory", "delete_memory" -> "保存或删除记忆";
      case "todo_create", "todo_update" -> "创建或更新待办";
      default -> "执行 " + toolName;
    };
  }
}
