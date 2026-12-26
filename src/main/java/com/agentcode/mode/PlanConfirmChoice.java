package com.agentcode.mode;

/**
 * 计划确认界面的四个选项。只有两个执行选项可以在本轮进行中改模式。
 */
public enum PlanConfirmChoice {
  EXECUTE_ASK,
  EXECUTE_EDIT_TURN,
  REVISE,
  STOP
}
