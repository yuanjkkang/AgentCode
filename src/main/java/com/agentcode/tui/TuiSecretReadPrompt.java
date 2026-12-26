package com.agentcode.tui;

import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.fs.SecretReadRequest;

/** 把阻塞式敏感读取确认桥接到 TUI 覆盖层。等待发生在工作线程。 */
final class TuiSecretReadPrompt implements SecretReadPrompt {
  private final TuiApp app;

  TuiSecretReadPrompt(TuiApp app) {
    this.app = app;
  }

  @Override
  public SecretReadDecision confirm(SecretReadRequest request) {
    return app.askSecretRead(request);
  }
}
