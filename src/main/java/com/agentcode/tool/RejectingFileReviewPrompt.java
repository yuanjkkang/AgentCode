package com.agentcode.tool;

/** 无交互时的缺省审查策略：一律拒绝写入。 */
public final class RejectingFileReviewPrompt implements FileReviewPrompt {
  public static final RejectingFileReviewPrompt INSTANCE = new RejectingFileReviewPrompt();

  private RejectingFileReviewPrompt() {
  }

  @Override
  public FileReviewDecision review(FileReviewRequest request) {
    return FileReviewDecision.reject("当前环境无法确认 Diff，已拒绝写入");
  }
}
