package com.agentcode.permissions;

import java.nio.file.Path;
import java.util.List;

/** 一次合并确认请求：命令审批、网络授权和外部路径授权放在同一次询问里。 */
public record CommandApprovalRequest(
    String commandSignature,
    boolean needsCommandApproval,
    String commandDanger,
    boolean needsNetwork,
    List<String> networkHosts,
    List<Path> outsidePaths,
    boolean canRemember,
    List<CommandRemember> rememberChoices
) {
  public CommandApprovalRequest {
    commandSignature = commandSignature == null ? "" : commandSignature;
    commandDanger = commandDanger == null ? "" : commandDanger;
    networkHosts = networkHosts == null ? List.of() : List.copyOf(networkHosts);
    outsidePaths = outsidePaths == null ? List.of() : List.copyOf(outsidePaths);
    rememberChoices = rememberChoices == null ? List.of() : List.copyOf(rememberChoices);
  }

  /** 旧调用方兼容：不展示记住选项。 */
  public CommandApprovalRequest(String commandSignature, boolean needsCommandApproval,
      String commandDanger, boolean needsNetwork, List<String> networkHosts, List<Path> outsidePaths) {
    this(commandSignature, needsCommandApproval, commandDanger, needsNetwork, networkHosts, outsidePaths,
        false, List.of());
  }
}
