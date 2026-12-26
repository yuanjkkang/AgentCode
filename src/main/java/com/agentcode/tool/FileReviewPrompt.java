package com.agentcode.tool;

/**
 * 向用户展示这一次 Diff，并返回接受或拒绝。
 *
 * <p>实现不得写磁盘。无交互环境必须失败关闭。
 */
public interface FileReviewPrompt {
  FileReviewDecision review(FileReviewRequest request);
}
