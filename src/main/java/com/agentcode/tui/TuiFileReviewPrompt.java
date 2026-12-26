package com.agentcode.tui;

import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewPrompt;
import com.agentcode.tool.FileReviewRequest;

/** 把阻塞式 Diff 审查桥接到 TUI 覆盖层。 */
final class TuiFileReviewPrompt implements FileReviewPrompt {
  private final TuiApp app;

  TuiFileReviewPrompt(TuiApp app) {
    this.app = app;
  }

  @Override
  public FileReviewDecision review(FileReviewRequest request) {
    return app.askFileReview(request);
  }
}
