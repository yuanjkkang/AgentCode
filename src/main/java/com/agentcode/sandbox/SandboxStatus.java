package com.agentcode.sandbox;

/** 当前命令隔离状态。{@code label} 只能是“已隔离”或“未隔离”。 */
public record SandboxStatus(boolean isolated, String label) {
  public static SandboxStatus ofIsolated() {
    return new SandboxStatus(true, "已隔离");
  }

  public static SandboxStatus ofUnisolated() {
    return new SandboxStatus(false, "未隔离");
  }
}
