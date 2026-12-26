package com.agentcode.evaluation;

/** 三端共用的策略说明。空文本表示当前没有可展示的原因。 */
public record StrategyNotice(String reason, String nextStep, String promptRequirement) {
  public static StrategyNotice empty() {
    return new StrategyNotice("", "", "");
  }

  public boolean isBlank() {
    return (reason == null || reason.isBlank()) && (nextStep == null || nextStep.isBlank());
  }

  public String display() {
    if (isBlank()) return "";
    if (nextStep == null || nextStep.isBlank() || nextStep.equals(reason)) {
      return reason == null ? "" : reason;
    }
    return reason + nextStep;
  }
}
