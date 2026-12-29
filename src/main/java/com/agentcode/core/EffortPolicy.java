package com.agentcode.core;

import com.agentcode.config.ReasoningEffort;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.TurnIntent;

/** 决定本轮实际使用的推理强度。自动档只对问答类请求降档。 */
public final class EffortPolicy {
  private EffortPolicy() {
  }

  public static ReasoningEffort resolve(ReasoningEffort configured, String task, TurnIntent intent,
      AgentMode mode, boolean deliveryActive) {
    if (configured == null) return ReasoningEffort.DEFAULT;
    if (configured != ReasoningEffort.AUTO) return configured;
    if (mode == AgentMode.PLAN || deliveryActive) return ReasoningEffort.DEFAULT;
    if (intent == TurnIntent.ANSWER || AnswerGapChecker.isGreeting(task) || AnswerGapChecker.shouldCheck(task)) {
      return ReasoningEffort.LOW;
    }
    return ReasoningEffort.DEFAULT;
  }

  public static ReasoningEffort forExplore(ReasoningEffort configured) {
    if (configured == null) return ReasoningEffort.DEFAULT;
    return configured == ReasoningEffort.AUTO ? ReasoningEffort.LOW : configured;
  }
}
