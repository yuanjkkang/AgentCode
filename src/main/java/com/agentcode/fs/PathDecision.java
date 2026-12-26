package com.agentcode.fs;

/** 路径规则对一次访问的判定。拒绝时 {@code reason} 可直接作为工具错误，且不得包含文件内容。 */
public record PathDecision(boolean allowed, String reason) {
  public static PathDecision allow() {
    return new PathDecision(true, null);
  }

  public static PathDecision deny(String reason) {
    return new PathDecision(false, reason);
  }
}
