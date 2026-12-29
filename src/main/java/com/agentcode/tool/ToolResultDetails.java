package com.agentcode.tool;

import java.util.List;

/**
 * 工具结果附带的结构化信息，不写入会话。
 * 带上下文的路径走这里，避免文件内容伪造出“已读”标记。
 */
public record ToolResultDetails(List<String> contextReadPaths) {
  public static final ToolResultDetails NONE = new ToolResultDetails(List.of());

  public ToolResultDetails {
    contextReadPaths = contextReadPaths == null ? List.of() : List.copyOf(contextReadPaths);
  }
}
