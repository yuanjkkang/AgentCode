package com.agentcode.sandbox;

import java.io.IOException;

/**
 * 审批通过后限制命令能碰到的范围。
 *
 * <p>不决定要不要跑这条命令。隔离失败时不得回退到未隔离执行。
 */
public interface CommandSandbox {
  SandboxStatus status();

  Process start(SandboxRequest request) throws IOException;

  static CommandSandbox systemDefault() {
    String os = System.getProperty("os.name", "").toLowerCase();
    if (os.contains("mac")) return new MacOsSeatbeltSandbox();
    return new UnisolatedCommandSandbox();
  }
}
