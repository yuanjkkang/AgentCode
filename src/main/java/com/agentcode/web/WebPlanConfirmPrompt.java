package com.agentcode.web;

import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmPrompt;
import com.agentcode.mode.PlanConfirmRequest;

/** Web 会话的计划确认提示，只负责把请求交给该会话的 Broker。 */
final class WebPlanConfirmPrompt implements PlanConfirmPrompt {
  private final WebPlanConfirmBroker broker;
  private final String sessionId;

  WebPlanConfirmPrompt(WebPlanConfirmBroker broker, String sessionId) {
    this.broker = broker;
    this.sessionId = sessionId;
  }

  @Override
  public PlanConfirmDecision confirm(PlanConfirmRequest request) {
    return broker.await(sessionId, request);
  }
}
