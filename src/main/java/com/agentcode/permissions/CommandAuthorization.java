package com.agentcode.permissions;

import java.nio.file.Path;
import java.util.List;

/** 合并确认后的执行许可。{@code allowNetwork} 只表示这一次命令可以出网。 */
public record CommandAuthorization(
    boolean allowed,
    boolean allowNetwork,
    List<Path> extraWritablePaths,
    String denialReason
) {
  public CommandAuthorization {
    extraWritablePaths = extraWritablePaths == null ? List.of() : List.copyOf(extraWritablePaths);
    denialReason = denialReason == null ? "" : denialReason;
  }

  public static CommandAuthorization deny(String reason) {
    return new CommandAuthorization(false, false, List.of(), reason);
  }

  public static CommandAuthorization allow(boolean allowNetwork, List<Path> extraWritablePaths) {
    return new CommandAuthorization(true, allowNetwork, extraWritablePaths, "");
  }
}
