package com.agentcode.sandbox;

import java.io.IOException;

/** Windows 和 Linux 本期不做完整隔离，直接启动进程并标明未隔离。 */
public final class UnisolatedCommandSandbox implements CommandSandbox {
  @Override
  public SandboxStatus status() {
    return SandboxStatus.ofUnisolated();
  }

  @Override
  public Process start(SandboxRequest request) throws IOException {
    return new ProcessBuilder(request.command())
        .directory(request.workspaceRoot().toFile())
        .redirectErrorStream(true)
        .start();
  }
}
