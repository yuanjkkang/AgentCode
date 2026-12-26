package com.agentcode.sandbox;

import java.nio.file.Path;
import java.util.List;

/** 一次命令启动请求。网络和额外可写路径只包含本次已授权的目标。 */
public record SandboxRequest(
    Path workspaceRoot,
    List<String> command,
    boolean allowNetwork,
    List<Path> extraWritablePaths,
    List<Path> allowedSecretReads,
    boolean allowWorkspaceWrite
) {
  public SandboxRequest {
    command = command == null ? List.of() : List.copyOf(command);
    extraWritablePaths = extraWritablePaths == null ? List.of() : List.copyOf(extraWritablePaths);
    allowedSecretReads = allowedSecretReads == null ? List.of() : List.copyOf(allowedSecretReads);
  }

  public SandboxRequest(Path workspaceRoot, List<String> command, boolean allowNetwork,
      List<Path> extraWritablePaths) {
    this(workspaceRoot, command, allowNetwork, extraWritablePaths, List.of(), true);
  }

  public SandboxRequest(Path workspaceRoot, List<String> command, boolean allowNetwork,
      List<Path> extraWritablePaths, List<Path> allowedSecretReads) {
    this(workspaceRoot, command, allowNetwork, extraWritablePaths, allowedSecretReads, true);
  }
}
