package com.agentcode.delivery;

/** 缺省交付确认：失败关闭，视为先停在这里。 */
public enum RejectingDeliveryConfirmPrompt implements DeliveryConfirmPrompt {
  INSTANCE;

  @Override
  public DeliveryConfirmDecision confirm(DeliveryConfirmRequest request) {
    return new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP);
  }
}
