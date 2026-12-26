package com.agentcode.mode;

/** 用户在计划确认界面上的选择。 */
public record PlanConfirmDecision(PlanConfirmChoice choice) {
  public PlanConfirmDecision {
    if (choice == null) choice = PlanConfirmChoice.STOP;
  }
}
