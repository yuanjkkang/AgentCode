package com.agentcode.mcp;

import java.util.List;

/** 一次 MCP 配置合并的服务器、连接状态和文件级错误。 */
public record McpMergeResult(
    List<McpServerConfig> servers,
    List<McpServerStatus> statuses,
    List<String> errors) {
  public McpMergeResult {
    servers = servers == null ? List.of() : List.copyOf(servers);
    statuses = statuses == null ? List.of() : List.copyOf(statuses);
    errors = errors == null ? List.of() : List.copyOf(errors);
  }
}
