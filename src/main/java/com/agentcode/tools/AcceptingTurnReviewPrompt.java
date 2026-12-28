package com.agentcode.tools;

/** 无交互环境使用的本轮审查提示。直接接受改动，不撤销。 */
public final class AcceptingTurnReviewPrompt implements TurnReviewPrompt {
  public static final AcceptingTurnReviewPrompt INSTANCE = new AcceptingTurnReviewPrompt();

  private AcceptingTurnReviewPrompt() {
  }

  @Override
  public TurnReviewDecision review(TurnReviewRequest request) {
    return TurnReviewDecision.accept();
  }
}
