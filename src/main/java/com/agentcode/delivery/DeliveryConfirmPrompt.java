package com.agentcode.delivery;

/**
 * 交付确认是界面动作，不是对话内容。
 *
 * <p>无交互、取消或无效输入都必须视为先停在这里。
 */
public interface DeliveryConfirmPrompt {
  DeliveryConfirmDecision confirm(DeliveryConfirmRequest request);
}
