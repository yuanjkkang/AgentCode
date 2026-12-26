package com.agentcode.evaluation;

import com.agentcode.tool.TurnVerificationState;
import com.agentcode.tool.VerificationOutcome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VerifyStrategyTest {
  @Test
  void failedVerifyActivatesIdleAndNextTurnPrompt() {
    SessionStrategyState state = SessionStrategyState.inMemory("v1");
    TurnVerificationState turn = new TurnVerificationState();
    turn.markEdited();
    turn.markTestOutcome(VerificationOutcome.failed("./mvnw test", "FAILURE expected"));
    state.recordTurnVerification(turn);

    assertTrue(state.noticeForIdle().display().contains("改后验证失败"));
    state.beginTurn();
    assertTrue(state.turnSnapshot().verifyFailed());
    assertTrue(state.promptRequirement().contains("先阅读失败摘要"));
    assertTrue(state.promptRequirement().contains("FAILURE expected"));
  }

  @Test
  void skippedVerifyDoesNotActivateFailureStrategy() {
    SessionStrategyState state = SessionStrategyState.inMemory("v1");
    TurnVerificationState turn = new TurnVerificationState();
    turn.markEdited();
    turn.markSkipped(VerificationOutcome.skipped("", "无法推断验证命令", "手动跑测试"));
    state.recordTurnVerification(turn);

    assertFalse(state.noticeForIdle().display().contains("改后验证失败"));
  }

  @Test
  void passedVerifyClearsStrategyAndShowsRecoveryOnce() {
    SessionStrategyState state = SessionStrategyState.inMemory("v1");
    TurnVerificationState failed = new TurnVerificationState();
    failed.markTestOutcome(VerificationOutcome.failed("./mvnw test", "boom"));
    state.recordTurnVerification(failed);

    TurnVerificationState passed = new TurnVerificationState();
    passed.markTestOutcome(VerificationOutcome.passed("./mvnw test"));
    state.recordTurnVerification(passed);

    assertFalse(state.noticeForIdle().display().contains("改后验证失败"));
    state.beginTurn();
    assertFalse(state.turnSnapshot().verifyFailed());
    assertTrue(state.noticeForTurnStart().display().contains("验证失败策略已恢复"));
    state.beginTurn();
    assertFalse(state.noticeForTurnStart().display().contains("验证失败策略已恢复"));
  }

  @Test
  void noticeForUpcomingTurnDoesNotConsumeRecovery() {
    SessionStrategyState state = SessionStrategyState.inMemory("v1");
    TurnVerificationState failed = new TurnVerificationState();
    failed.markTestOutcome(VerificationOutcome.failed("./mvnw test", "boom"));
    state.recordTurnVerification(failed);
    TurnVerificationState passed = new TurnVerificationState();
    passed.markTestOutcome(VerificationOutcome.passed("./mvnw test"));
    state.recordTurnVerification(passed);

    assertTrue(state.noticeForUpcomingTurn().display().contains("验证失败策略已恢复"));
    assertTrue(state.noticeForUpcomingTurn().display().contains("验证失败策略已恢复"));
    state.beginTurn();
    assertTrue(state.noticeForTurnStart().display().contains("验证失败策略已恢复"));
  }

  @Test
  void failedTestDoesNotIncreaseConsecutiveToolFailures() {
    SessionStrategyState state = SessionStrategyState.inMemory("v1");
    assertEquals(0, state.consecutiveToolFailures());
  }
}
