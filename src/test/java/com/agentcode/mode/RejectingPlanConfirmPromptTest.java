package com.agentcode.mode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RejectingPlanConfirmPromptTest {
  @Test
  void noInteractionIsTreatedAsStop() {
    PlanConfirmDecision decision = RejectingPlanConfirmPrompt.INSTANCE.confirm(
        new PlanConfirmRequest("改 README，风险是文档过期"));

    assertEquals(PlanConfirmChoice.STOP, decision.choice());
  }
}
