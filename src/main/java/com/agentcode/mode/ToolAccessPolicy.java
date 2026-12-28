package com.agentcode.mode;

import com.agentcode.mcp.McpBackedTool;
import com.agentcode.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 按当前模式裁剪发给模型的工具，并在真正执行前再检查一次。
 *
 * <p>界面不判断工具是否只读。计划和只读拒绝全部动态 MCP。
 * 评估轮另按允许名单拦截，只放行带只读标记的动态 MCP，不把会话切到只读。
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
      "find_definition", "find_references", "find_implementations",
      "explore");

  /** 评估轮允许的阅读工具。网络阅读不在产品规定的阅读范围里。 */
  private static final Set<String> ANSWER_TOOLS = Set.of(
      "list_files", "grep_files", "glob_files", "read_file",
      "git_status", "git_diff", "git_log",
      "checkpoint_list", "undo_list",
      "list_memory", "todo_list",
      "list_skills", "load_skill",
      "list_mcp_resources", "read_mcp_resource", "list_mcp_prompts", "get_mcp_prompt",
      "ask_user",
      "find_definition", "find_references", "find_implementations",
      "explore");

  private ToolAccessPolicy() {
  }

  public static List<ToolDefinition> visibleTools(AgentMode mode, List<ToolDefinition> tools) {
    return visibleTools(mode, TurnIntent.WORK, tools);
  }

  /** 按模式和本轮目标裁剪可见工具。评估轮不把拒绝名单发给模型。 */
  public static List<ToolDefinition> visibleTools(
      AgentMode mode,
      TurnIntent intent,
      List<ToolDefinition> tools
  ) {
    if (tools == null || tools.isEmpty()) return List.of();
    if (mode == null && (intent == null || intent == TurnIntent.WORK)) return List.copyOf(tools);
    List<ToolDefinition> visible = new ArrayList<>();
    for (ToolDefinition tool : tools) {
      boolean mcpReadOnly = tool instanceof McpBackedTool backed && backed.readOnly();
      if (allows(mode, intent, tool.name(), mcpReadOnly)) visible.add(tool);
    }
    return List.copyOf(visible);
  }

  public static boolean allows(AgentMode mode, String toolName) {
    return allows(mode, TurnIntent.WORK, toolName, false);
  }

  /**
   * 先看模式，再看本轮目标。评估轮在没有模式控制器时仍按允许名单拦截。
   */
  public static boolean allows(AgentMode mode, TurnIntent intent, String toolName, boolean mcpReadOnly) {
    if (toolName == null) return true;
    TurnIntent resolved = intent == null ? TurnIntent.WORK : intent;
    if (resolved != TurnIntent.ANSWER) {
      return allowsByMode(mode, toolName);
    }
    if (toolName.startsWith("mcp_")) {
      if (mode == AgentMode.PLAN || mode == AgentMode.READONLY) return false;
      return mcpReadOnly;
    }
    if (mode != null && !allowsByMode(mode, toolName) && !("present_plan".equals(toolName) && mode == AgentMode.PLAN)) {
      return false;
    }
    if ("present_delivery_doc".equals(toolName) || "record_delivery_review".equals(toolName)) {
      return false;
    }
    if (ANSWER_TOOLS.contains(toolName)) return true;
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

  /** 评估轮拒绝写入和命令时，告诉用户下一步再发明确修改要求。 */
  public static String answerDenialMessage() {
    return "本轮只要评估，未改文件。如需修改，请再发一条明确的修改要求。";
  }

  /**
   * 模式拒绝优先用模式文案。评估轮额外拒绝时用评估文案。
   */
  public static String denialMessage(AgentMode mode, TurnIntent intent, String toolName, String action) {
    if (mode != null && !allowsByMode(mode, toolName)) {
      return denialMessage(mode, action);
    }
    if (intent == TurnIntent.ANSWER && !allows(mode, intent, toolName, false)) {
      return answerDenialMessage();
    }
    return denialMessage(mode, action);
  }

  private static boolean allowsByMode(AgentMode mode, String toolName) {
    if (mode == null || toolName == null) return true;
    if (mode != AgentMode.PLAN && mode != AgentMode.READONLY) return true;
    if ("present_delivery_doc".equals(toolName) || "record_delivery_review".equals(toolName)) return false;
    if (READ_TOOLS.contains(toolName)) return true;
    return mode == AgentMode.PLAN && "present_plan".equals(toolName);
  }
}
