package com.agentcode.tools;

/** 用户对本轮改动审查的决定。 */
public record TurnReviewDecision(boolean accepted, boolean shouldUndo) {
  public static TurnReviewDecision accept() {
    return new TurnReviewDecision(true, false);
  }

  public static TurnReviewDecision undo() {
    return new TurnReviewDecision(false, true);
  }
}
