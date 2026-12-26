package com.agentcode.evaluation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionStrategyStateTest {
  @TempDir Path tempDir;

  @Test
  void twoConsecutiveFailuresActivateCheckOnNextTurn() {
    SessionStrategyState state = SessionStrategyState.inMemory("s1");
    state.recordToolResult(false);
    assertTrue(state.noticeForIdle().isBlank());
    state.recordToolResult(false);

    assertTrue(state.noticeForIdle().display().contains("连续工具失败"));
    state.beginTurn();
    assertTrue(state.turnSnapshot().checkBeforeEdit());
    assertTrue(state.noticeForTurnStart().display().contains("连续工具失败"));
    assertTrue(state.promptRequirement().contains("先核对相关文件和最近命令输出"));
  }

  @Test
  void successClearsFailureStrategyAndShowsRecoveryOnce() {
    SessionStrategyState state = SessionStrategyState.inMemory("s1");
    state.recordToolResult(false);
    state.recordToolResult(false);
    state.beginTurn();
    state.recordToolResult(true);

    assertFalse(state.noticeForIdle().display().contains("连续工具失败"));
    state.beginTurn();
    assertFalse(state.turnSnapshot().checkBeforeEdit());
    assertTrue(state.noticeForTurnStart().display().contains("失败策略已恢复"));
    assertTrue(state.promptRequirement().isBlank());
    state.beginTurn();
    assertFalse(state.noticeForTurnStart().display().contains("失败策略已恢复"));
  }

  @Test
  void twoAutoCompactsKeepNarrowTaskUntilNewSession() {
    SessionStrategyState state = SessionStrategyState.inMemory("s1");
    state.beginTurn();
    state.recordAutoCompact();
    assertFalse(state.turnSnapshot().narrowTask());
    state.recordAutoCompact();
    assertFalse(state.turnSnapshot().narrowTask());
    assertTrue(state.noticeForIdle().display().contains("收窄任务"));

    state.beginTurn();
    assertTrue(state.turnSnapshot().narrowTask());
    assertTrue(state.promptRequirement().contains("收窄当前任务"));
  }

  @Test
  void persistAndReloadKeepsCompactPrompt() throws Exception {
    Path file = tempDir.resolve("s1.strategy.json");
    SessionStrategyStore store = new SessionStrategyStore(file.getParent());
    SessionStrategyState state = SessionStrategyState.load(store, "s1");
    state.recordAutoCompact();
    state.recordAutoCompact();
    state.save();

    SessionStrategyState restored = SessionStrategyState.load(store, "s1");
    assertTrue(restored.noticeForIdle().display().contains("收窄任务"));
    restored.beginTurn();
    assertTrue(restored.turnSnapshot().narrowTask());
    assertTrue(Files.isRegularFile(file));
  }
}
