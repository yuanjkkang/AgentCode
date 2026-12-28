package com.agentcode.delivery;

/** 用户在交付确认界面上的选择。 */
public record DeliveryConfirmDecision(DeliveryConfirmChoice choice) {
  public DeliveryConfirmDecision {
    if (choice == null) choice = DeliveryConfirmChoice.STOP;
  }
}
