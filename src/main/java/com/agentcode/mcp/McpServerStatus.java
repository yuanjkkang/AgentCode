package com.agentcode.mcp;

/** 合并后的单个 MCP 服务器状态。{@code error} 在可用时为空字符串。 */
public record McpServerStatus(String name, String source, boolean ok, String error) {
  public McpServerStatus {
    error = error == null ? "" : error;
  }
}
