package com.agentcode.web;

import com.agentcode.delivery.DeliveryConfirmDecision;
import com.agentcode.delivery.DeliveryConfirmPrompt;
import com.agentcode.delivery.DeliveryConfirmRequest;

/** Web 会话的交付确认提示，只负责把请求交给该会话的 Broker。 */
final class WebDeliveryConfirmPrompt implements DeliveryConfirmPrompt {
  private final WebDeliveryConfirmBroker broker;
  private final String sessionId;

  WebDeliveryConfirmPrompt(WebDeliveryConfirmBroker broker, String sessionId) {
    this.broker = broker;
    this.sessionId = sessionId;
  }

  @Override
  public DeliveryConfirmDecision confirm(DeliveryConfirmRequest request) {
    return broker.await(sessionId, request);
  }
}
