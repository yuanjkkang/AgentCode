package com.agentcode.tool;

/** 测试用审查策略：显式接受这一次 Diff。生产路径不得把它当作缺省。 */
public final class AcceptingFileReviewPrompt implements FileReviewPrompt {
  public static final AcceptingFileReviewPrompt INSTANCE = new AcceptingFileReviewPrompt();

  private AcceptingFileReviewPrompt() {
  }

  @Override
  public FileReviewDecision review(FileReviewRequest request) {
    return FileReviewDecision.accept();
  }
}
