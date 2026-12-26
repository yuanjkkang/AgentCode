package com.agentcode.web;

import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalPrompt;
import com.agentcode.permissions.CommandApprovalRequest;

/** Web 会话的命令合并确认，只负责把请求交给该会话的 Broker。 */
final class WebCommandApprovalPrompt implements CommandApprovalPrompt {
  private final WebCommandApprovalBroker broker;
  private final String sessionId;

  WebCommandApprovalPrompt(WebCommandApprovalBroker broker, String sessionId) {
    this.broker = broker;
    this.sessionId = sessionId;
  }

  @Override
  public CommandApprovalDecision approve(CommandApprovalRequest request) {
    return broker.await(sessionId, request);
  }
}
