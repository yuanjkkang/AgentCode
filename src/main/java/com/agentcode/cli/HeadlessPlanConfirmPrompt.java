package com.agentcode.cli;

import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmPrompt;
import com.agentcode.mode.PlanConfirmRequest;

/** 无头计划确认：不询问，视为先停在这里，并保留计划全文给调用方。 */
final class HeadlessPlanConfirmPrompt implements PlanConfirmPrompt {
  private final TurnReport report;
  private String lastPlanText = "";

  HeadlessPlanConfirmPrompt(TurnReport report) {
    this.report = report;
  }

  String lastPlanText() {
    return lastPlanText;
  }

  @Override
  public PlanConfirmDecision confirm(PlanConfirmRequest request) {
    lastPlanText = request == null || request.planText() == null ? "" : request.planText();
    if (report != null) {
      report.recordDenial("确认计划", "无头任务不能确认计划并进入执行。", "可回到交互界面确认计划。");
    }
    return new PlanConfirmDecision(PlanConfirmChoice.STOP);
  }
}
