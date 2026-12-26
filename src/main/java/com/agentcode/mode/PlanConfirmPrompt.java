package com.agentcode.mode;

/**
 * 计划确认是界面动作，不是对话内容。
 *
 * <p>无交互、取消或无效输入都必须视为停止，保持计划模式。
 */
public interface PlanConfirmPrompt {
  PlanConfirmDecision confirm(PlanConfirmRequest request);
}
