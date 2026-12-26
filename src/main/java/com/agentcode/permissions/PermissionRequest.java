package com.agentcode.permissions;

import java.util.List;

public record PermissionRequest(
    PermissionKind kind,
    String summary,
    String scope,
    List<PermissionDecision> choices) {

  public PermissionRequest {
    if (kind == null) {
      throw new IllegalArgumentException("权限请求种类不能为空");
    }
  }

  /** 兼容旧调用方传入的协议字符串。无法识别时失败关闭。 */
  public PermissionRequest(String kind, String summary, String scope, List<PermissionDecision> choices) {
    this(requireKind(kind), summary, scope, choices);
  }

  private static PermissionKind requireKind(String raw) {
    PermissionKind parsed = PermissionKind.fromWireName(raw);
    if (parsed == null) {
      throw new IllegalArgumentException("无法识别的权限请求种类");
    }
    return parsed;
  }
}
