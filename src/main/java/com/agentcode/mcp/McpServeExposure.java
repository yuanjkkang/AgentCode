package com.agentcode.mcp;

import java.util.Set;

/** 对外 MCP 的工具暴露级别。列表只展示只读工具。 */
public enum McpServeExposure {
  LISTED_READ,
  SAVED_PERMISSION,
  ALWAYS_DENY;

  private static final Set<String> LISTED = Set.of(
      "list_files", "grep_files", "glob_files", "read_file",
      "find_definition", "find_references", "find_implementations",
      "git_status", "git_diff", "git_log");
  private static final Set<String> SAVED = Set.of(
      "write_file", "edit_file", "patch_file", "modify_file", "run_command");

  public static McpServeExposure of(String toolName) {
    if (toolName == null) return ALWAYS_DENY;
    if (LISTED.contains(toolName)) return LISTED_READ;
    if (SAVED.contains(toolName)) return SAVED_PERMISSION;
    return ALWAYS_DENY;
  }

  public static Set<String> listedTools() {
    return LISTED;
  }
}
