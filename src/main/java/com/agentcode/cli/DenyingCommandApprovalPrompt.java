package com.agentcode.cli;

import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalPrompt;
import com.agentcode.permissions.CommandApprovalRequest;

/** 无头命令确认：需要人批准的命令、网络和外部路径一律拒绝。 */
final class DenyingCommandApprovalPrompt implements CommandApprovalPrompt {
  private final TurnReport report;

  DenyingCommandApprovalPrompt(TurnReport report) {
    this.report = report;
  }

  @Override
  public CommandApprovalDecision approve(CommandApprovalRequest request) {
    if (report != null) {
      report.recordDenial("执行命令", "无头任务不能批准这次命令、网络或外部路径。",
          "可回到交互界面确认，或改用不需要审批的命令。");
    }
    return CommandApprovalDecision.deny();
  }
}
