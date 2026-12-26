package com.agentcode.permissions;

/** 命令、网络和外部路径的合并确认。无交互时必须拒绝。 */
@FunctionalInterface
public interface CommandApprovalPrompt {
  CommandApprovalDecision approve(CommandApprovalRequest request);
}
