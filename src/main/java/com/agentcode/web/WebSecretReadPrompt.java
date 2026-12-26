package com.agentcode.web;

import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.fs.SecretReadRequest;

/** Web 会话的敏感读取提示，只负责把请求交给该会话的 Broker。 */
final class WebSecretReadPrompt implements SecretReadPrompt {
  private final WebSecretReadBroker broker;
  private final String sessionId;

  WebSecretReadPrompt(WebSecretReadBroker broker, String sessionId) {
    this.broker = broker;
    this.sessionId = sessionId;
  }

  @Override
  public SecretReadDecision confirm(SecretReadRequest request) {
    return broker.await(sessionId, request);
  }
}
