package com.agentcode.tui;

import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmPrompt;
import com.agentcode.mode.PlanConfirmRequest;

/** 把阻塞式计划确认桥接到 TUI 覆盖层。等待发生在工作线程，事件循环继续收键。 */
final class TuiPlanConfirmPrompt implements PlanConfirmPrompt {
  private final TuiApp app;

  TuiPlanConfirmPrompt(TuiApp app) {
    this.app = app;
  }

  @Override
  public PlanConfirmDecision confirm(PlanConfirmRequest request) {
    return app.askPlanConfirm(request);
  }
}
