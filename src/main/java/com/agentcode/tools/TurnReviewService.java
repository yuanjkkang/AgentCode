package com.agentcode.tools;

import com.agentcode.git.GitCheckpointService;
import com.agentcode.tool.ToolResult;
import java.nio.file.Path;
import java.util.List;

/**
 * 本轮结束后集中审查工作区改动。
 *
 * <p>对照本轮开始时的检查点列出改动。用户可以接受保留改动，或撤销回到本轮开始前。
 * 没有可用检查点时仍可列出改动，但撤销不可用。
 */
public final class TurnReviewService {
  private final GitCheckpointService checkpointService;
  private final TurnReviewPrompt prompt;

  private long waitMillis;

  /** 累计等待用户审查的毫秒数。 */
  public long waitMillis() {
    return waitMillis;
  }

  public TurnReviewService(GitCheckpointService checkpointService, TurnReviewPrompt prompt) {
    this.checkpointService = checkpointService;
    this.prompt = prompt;
  }

  /**
   * 打开本轮审查。返回审查结论。没有改动时返回接受。
   *
   * @param cwd 当前执行工作区
   * @param turnStartCheckpoint 本轮开始时的检查点哈希，可能为空
   */
  public TurnReviewDecision openTurnReview(Path cwd, String turnStartCheckpoint) {
    List<Path> changedFiles = turnStartCheckpoint == null || turnStartCheckpoint.isBlank()
        ? List.of()
        : checkpointService.diffCheckpoint(cwd, turnStartCheckpoint).stream()
            .map(Path::of).toList();
    if (changedFiles.isEmpty()) {
      return TurnReviewDecision.accept();
    }
    boolean canUndo = turnStartCheckpoint != null && !turnStartCheckpoint.isBlank()
        && checkpointService.isGitRepo(cwd);
    long start = System.currentTimeMillis();
    TurnReviewDecision decision = prompt.review(new TurnReviewRequest(changedFiles, canUndo));
    waitMillis += System.currentTimeMillis() - start;
    if (decision == null) {
      return TurnReviewDecision.accept();
    }
    if (decision.shouldUndo() && canUndo) {
      ToolResult restore = checkpointService.restoreCheckpoint(cwd, turnStartCheckpoint);
      if (!restore.ok()) {
        // 恢复失败时按接受处理，避免在失败状态下留下不一致状态。
        return TurnReviewDecision.accept();
      }
    }
    return decision;
  }
}
