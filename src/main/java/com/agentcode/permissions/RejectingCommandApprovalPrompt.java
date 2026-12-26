package com.agentcode.permissions;

/** 缺省命令确认策略。无界面时拒绝执行、拒绝网络、拒绝外部路径。 */
public final class RejectingCommandApprovalPrompt implements CommandApprovalPrompt {
  public static final RejectingCommandApprovalPrompt INSTANCE = new RejectingCommandApprovalPrompt();

  private RejectingCommandApprovalPrompt() {
  }

  @Override
  public CommandApprovalDecision approve(CommandApprovalRequest request) {
    return CommandApprovalDecision.deny();
  }
}
