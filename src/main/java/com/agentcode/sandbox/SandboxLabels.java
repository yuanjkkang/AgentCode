package com.agentcode.sandbox;

/** 三端共用的隔离状态文案。只有当前系统真正启用隔离时才显示“已隔离”。 */
public final class SandboxLabels {
  private SandboxLabels() {
  }

  public static String current() {
    return CommandSandbox.systemDefault().status().label();
  }
}
