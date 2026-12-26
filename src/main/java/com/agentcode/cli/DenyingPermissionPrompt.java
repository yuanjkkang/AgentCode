package com.agentcode.cli;

import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionKind;
import com.agentcode.permissions.PermissionPrompt;
import com.agentcode.permissions.PermissionRequest;
import com.agentcode.permissions.PermissionResponse;

/** 无头改文件审批：一律拒绝，并把原因和下一步记入本轮报告。 */
final class DenyingPermissionPrompt implements PermissionPrompt {
  private final TurnReport report;

  DenyingPermissionPrompt(TurnReport report) {
    this.report = report;
  }

  @Override
  public PermissionDecision ask(PermissionRequest request) {
    return askDetailed(request).decision();
  }

  @Override
  public PermissionResponse askDetailed(PermissionRequest request) {
    boolean edit = request != null && request.kind() == PermissionKind.EDIT;
    String action = edit ? "改文件" : "执行命令";
    String reason = edit
        ? "无头任务不能在当前模式下改文件。"
        : "无头任务不能批准这次命令。";
    String nextStep = edit
        ? "可改用 --mode edit，或回到交互界面确认。"
        : "可回到交互界面确认，或改用不需要审批的命令。";
    if (report != null) report.recordDenial(action, reason, nextStep);
    return new PermissionResponse(PermissionDecision.DENY_ONCE, reason + nextStep);
  }
}
