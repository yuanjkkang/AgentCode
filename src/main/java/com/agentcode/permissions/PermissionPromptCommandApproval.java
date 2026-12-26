package com.agentcode.permissions;

import java.util.List;

/**
 * 旧测试和仅注入 {@link PermissionPrompt} 的调用方：命令审批仍走原提示。
 *
 * <p>网络和外部路径不自动放开。生产路径应注入真正的 {@link CommandApprovalPrompt}。
 */
final class PermissionPromptCommandApproval implements CommandApprovalPrompt {
  private final PermissionPrompt prompt;
  private final PermissionManager permissions;

  PermissionPromptCommandApproval(PermissionPrompt prompt, PermissionManager permissions) {
    this.prompt = prompt;
    this.permissions = permissions;
  }

  @Override
  public CommandApprovalDecision approve(CommandApprovalRequest request) {
    if (request.needsNetwork() || !request.outsidePaths().isEmpty()) {
      if (!request.needsCommandApproval()) {
        return CommandApprovalDecision.deny();
      }
    }
    if (!request.needsCommandApproval()) {
      return CommandApprovalDecision.allowCommand();
    }
    PermissionResponse response = prompt.askDetailed(new PermissionRequest(
        PermissionKind.COMMAND,
        request.commandDanger().isBlank()
            ? "Allow command? " + request.commandSignature()
            : "Allow command? " + request.commandDanger(),
        request.commandSignature(),
        List.of(PermissionDecision.ALLOW_ONCE, PermissionDecision.ALLOW_ALWAYS, PermissionDecision.ALLOW_TURN,
            PermissionDecision.DENY_ONCE, PermissionDecision.DENY_ALWAYS, PermissionDecision.DENY_WITH_FEEDBACK)));
    permissions.rememberCommandDecision(request.commandSignature(), response);
    boolean allowed = response.decision() == PermissionDecision.ALLOW_ONCE
        || response.decision() == PermissionDecision.ALLOW_ALWAYS
        || response.decision() == PermissionDecision.ALLOW_TURN;
    if (!allowed) return CommandApprovalDecision.deny();
    if (request.needsNetwork() || !request.outsidePaths().isEmpty()) {
      return CommandApprovalDecision.deny();
    }
    return CommandApprovalDecision.allowCommand();
  }
}
