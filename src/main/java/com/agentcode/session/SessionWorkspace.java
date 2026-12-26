package com.agentcode.session;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.git.GitWorktreeService;
import java.nio.file.Path;

/**
 * 解析会话实际执行目录。
 *
 * <p>没有 worktree 时回到项目目录。已登记的 worktree 必须能在当前仓库中找到，
 * 否则失败关闭，避免会话写到错误的工作区。
 */
public final class SessionWorkspace {
  private SessionWorkspace() {
  }

  public static Path resolve(Path projectCwd, SessionStore.SessionSummary summary) {
    Path project = CanonicalPath.resolve(projectCwd);
    if (summary == null || summary.worktreePath() == null || summary.worktreePath().isBlank()) {
      return project;
    }
    Path worktree = CanonicalPath.resolve(Path.of(summary.worktreePath()));
    if (!new GitWorktreeService(project).isRegistered(worktree)) {
      throw new IllegalStateException("Session worktree is unavailable: " + worktree);
    }
    return worktree;
  }
}
