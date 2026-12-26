package com.agentcode.tui;

import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalPrompt;
import com.agentcode.permissions.CommandApprovalRequest;

/** 把阻塞式命令合并确认桥接到 TUI 覆盖层。等待发生在工作线程。 */
final class TuiCommandApprovalPrompt implements CommandApprovalPrompt {
  private final TuiApp app;

  TuiCommandApprovalPrompt(TuiApp app) {
    this.app = app;
  }

  @Override
  public CommandApprovalDecision approve(CommandApprovalRequest request) {
    return app.askCommandApproval(request);
  }
}
