package com.agentcode.mode;

import com.agentcode.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 按当前模式裁剪发给模型的工具，并在真正执行前再检查一次。
 *
 * <p>界面不判断工具是否只读。MCP 动态工具目前没有只读标记，计划和只读下一律不可用。
 */
public final class ToolAccessPolicy {
  private static final Set<String> READ_TOOLS = Set.of(
      "list_files", "grep_files", "glob_files", "read_file",
      "git_status", "git_diff", "git_log",
      "checkpoint_list", "undo_list",
      "list_memory", "todo_list",
      "list_skills", "load_skill",
      "list_mcp_resources", "read_mcp_resource", "list_mcp_prompts", "get_mcp_prompt",
      "ask_user",
      "web_search", "web_fetch",
      "explore");

  private ToolAccessPolicy() {
  }

  public static List<ToolDefinition> visibleTools(AgentMode mode, List<ToolDefinition> tools) {
    if (tools == null || tools.isEmpty()) return List.of();
    if (mode == null) return List.copyOf(tools);
    List<ToolDefinition> visible = new ArrayList<>();
    for (ToolDefinition tool : tools) {
      if (allows(mode, tool.name())) visible.add(tool);
    }
    return List.copyOf(visible);
  }

  public static boolean allows(AgentMode mode, String toolName) {
    if (mode == null || toolName == null) return true;
    if (mode != AgentMode.PLAN && mode != AgentMode.READONLY) return true;
    if (READ_TOOLS.contains(toolName)) return true;
    return mode == AgentMode.PLAN && "present_plan".equals(toolName);
  }

  /** 计划和只读拒绝时给出产品规定的下一步，不写成路径越权。 */
  public static String denialMessage(AgentMode mode, String action) {
    String what = action == null || action.isBlank() ? "该操作" : action;
    if (mode == AgentMode.PLAN) {
      return "当前是计划模式，不能" + what + "。请先确认计划，或在确认界面关闭后执行 /act。";
    }
    if (mode == AgentMode.READONLY) {
      return "当前是只读模式，不能" + what + "。请切换到改前询问后再试。";
    }
    return "当前模式不允许" + what + "。";
  }
}
