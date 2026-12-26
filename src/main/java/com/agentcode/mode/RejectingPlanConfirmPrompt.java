package com.agentcode.mode;

/** 无交互时的缺省计划确认：视为先停在这里，不进入执行。 */
public final class RejectingPlanConfirmPrompt implements PlanConfirmPrompt {
  public static final RejectingPlanConfirmPrompt INSTANCE = new RejectingPlanConfirmPrompt();

  private RejectingPlanConfirmPrompt() {
  }

  @Override
  public PlanConfirmDecision confirm(PlanConfirmRequest request) {
    return new PlanConfirmDecision(PlanConfirmChoice.STOP);
  }
}
