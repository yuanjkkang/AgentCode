package com.agentcode.cli;

import java.util.ArrayList;
import java.util.List;

/**
 * 收集一轮无头任务里的拒绝动作、测试结果和是否跳过 Diff。
 *
 * <p>运行时根据这份报告追加摘要，不从工具错误字符串里反推。
 */
public final class TurnReport {
  private final List<DeniedAction> deniedActions = new ArrayList<>();
  private boolean skippedDiffReview;

  public synchronized void recordDenial(String action, String reason, String nextStep) {
    deniedActions.add(new DeniedAction(
        action == null ? "" : action,
        reason == null ? "" : reason,
        nextStep == null ? "" : nextStep));
  }

  public synchronized void markSkippedDiffReview() {
    skippedDiffReview = true;
  }

  public synchronized List<DeniedAction> deniedActions() {
    return List.copyOf(deniedActions);
  }

  public synchronized boolean skippedDiffReview() {
    return skippedDiffReview;
  }

  public record DeniedAction(String action, String reason, String nextStep) {
  }
}
