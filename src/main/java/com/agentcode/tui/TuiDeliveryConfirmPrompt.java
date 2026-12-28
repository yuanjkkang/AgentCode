package com.agentcode.tui;

import com.agentcode.delivery.DeliveryConfirmDecision;
import com.agentcode.delivery.DeliveryConfirmPrompt;
import com.agentcode.delivery.DeliveryConfirmRequest;

/** 把阻塞式交付确认桥接到 TUI 覆盖层。等待发生在工作线程。 */
final class TuiDeliveryConfirmPrompt implements DeliveryConfirmPrompt {
  private final TuiApp app;

  TuiDeliveryConfirmPrompt(TuiApp app) {
    this.app = app;
  }

  @Override
  public DeliveryConfirmDecision confirm(DeliveryConfirmRequest request) {
    return app.askDeliveryConfirm(request);
  }
}
