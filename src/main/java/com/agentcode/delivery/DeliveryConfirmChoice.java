package com.agentcode.delivery;

/** 交付确认选项。无交互时一律视为先停在这里。 */
public enum DeliveryConfirmChoice {
  CONFIRM,
  REVISE,
  STOP,
  ENTER,
  DAILY,
  RESUME,
  NEW_TASK,
  CONFIRM_BASELINE,
  CLOSE
}
