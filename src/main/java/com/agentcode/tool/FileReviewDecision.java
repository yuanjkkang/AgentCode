package com.agentcode.tool;

/** 用户对这一次 Diff 的决定。拒绝时可附带给模型的原因。 */
public record FileReviewDecision(boolean accepted, String feedback) {
  public static FileReviewDecision accept() {
    return new FileReviewDecision(true, null);
  }

  public static FileReviewDecision reject(String feedback) {
    String normalized = feedback == null || feedback.isBlank() ? null : feedback.strip();
    return new FileReviewDecision(false, normalized);
  }
}
