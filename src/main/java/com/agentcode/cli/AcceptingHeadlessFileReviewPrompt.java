package com.agentcode.cli;

import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewPrompt;
import com.agentcode.tool.FileReviewRequest;

/**
 * 无头 {@code --mode edit} 的 Diff 策略：跳过确认界面，直接接受。
 *
 * <p>落盘前复核仍由 {@code FileReviewService} 执行。本类型只替换确认界面。
 */
final class AcceptingHeadlessFileReviewPrompt implements FileReviewPrompt {
  private final TurnReport report;

  AcceptingHeadlessFileReviewPrompt(TurnReport report) {
    this.report = report;
  }

  @Override
  public FileReviewDecision review(FileReviewRequest request) {
    if (report != null) report.markSkippedDiffReview();
    return FileReviewDecision.accept();
  }
}
