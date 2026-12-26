package com.agentcode.tool;

/**
 * 已保存允许规则命中后跳过交互 Diff。落盘前仍由审查管道复核磁盘。
 *
 * <p>只给对外 MCP 在规则已放行后使用，不能当作无交互缺省。
 */
public final class SavedAllowFileReviewPrompt implements FileReviewPrompt {
  public static final SavedAllowFileReviewPrompt INSTANCE = new SavedAllowFileReviewPrompt();

  private SavedAllowFileReviewPrompt() {
  }

  @Override
  public FileReviewDecision review(FileReviewRequest request) {
    return FileReviewDecision.accept();
  }
}
