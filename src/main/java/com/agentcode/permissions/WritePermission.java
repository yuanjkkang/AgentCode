package com.agentcode.permissions;

/**
 * 写文件权限判定。拒绝时带上可展示的原因，计划和只读不得写成路径越权。
 */
public record WritePermission(boolean allowed, String denialMessage) {
  public static WritePermission allow() {
    return new WritePermission(true, "");
  }

  public static WritePermission deny(String denialMessage) {
    return new WritePermission(false, denialMessage == null ? "" : denialMessage);
  }
}
