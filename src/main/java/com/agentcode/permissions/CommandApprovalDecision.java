package com.agentcode.permissions;

import java.nio.file.Path;
import java.util.List;

/** 用户对一次合并确认的决定。未出现在允许列表中的主机或路径继续拒绝。 */
public record CommandApprovalDecision(
    boolean commandAllowed,
    List<String> allowedNetworkHosts,
    boolean allowUnparsedNetwork,
    List<Path> allowedOutsidePaths
) {
  public CommandApprovalDecision {
    allowedNetworkHosts = allowedNetworkHosts == null ? List.of() : List.copyOf(allowedNetworkHosts);
    allowedOutsidePaths = allowedOutsidePaths == null ? List.of() : List.copyOf(allowedOutsidePaths);
  }

  public static CommandApprovalDecision deny() {
    return new CommandApprovalDecision(false, List.of(), false, List.of());
  }

  public static CommandApprovalDecision allowCommand() {
    return new CommandApprovalDecision(true, List.of(), false, List.of());
  }
}
