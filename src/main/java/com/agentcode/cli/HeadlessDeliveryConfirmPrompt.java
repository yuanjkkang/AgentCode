package com.agentcode.cli;

import com.agentcode.delivery.DeliveryConfirmChoice;
import com.agentcode.delivery.DeliveryConfirmDecision;
import com.agentcode.delivery.DeliveryConfirmNotes;
import com.agentcode.delivery.DeliveryConfirmPrompt;
import com.agentcode.delivery.DeliveryConfirmRequest;

/** 无头交付确认：不询问，视为先停在这里。 */
final class HeadlessDeliveryConfirmPrompt implements DeliveryConfirmPrompt {
  private final TurnReport report;

  HeadlessDeliveryConfirmPrompt(TurnReport report) {
    this.report = report;
  }

  @Override
  public DeliveryConfirmDecision confirm(DeliveryConfirmRequest request) {
    if (report != null) {
      report.recordDenial("确认交付", DeliveryConfirmNotes.headlessStop(), "可回到交互界面确认。");
    }
    return new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP);
  }
}
