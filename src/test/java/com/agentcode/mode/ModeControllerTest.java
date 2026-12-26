package com.agentcode.mode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModeControllerTest {
  @Test
  void newSessionDefaultsToAsk() {
    ModeController mode = new ModeController();

    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void idleSwitchChangesMode() {
    ModeController mode = new ModeController();

    ModeChangeResult result = mode.switchIdle(AgentMode.PLAN);

    assertTrue(result.changed());
    assertEquals(AgentMode.PLAN, mode.current());
    assertEquals(AgentMode.ASK, mode.modeBeforePlan());
  }

  @Test
  void switchDuringTurnIsRejectedAndKeepsMode() {
    ModeController mode = new ModeController();
    mode.beginTurn();

    ModeChangeResult result = mode.switchIdle(AgentMode.READONLY);

    assertFalse(result.changed());
    assertEquals(AgentMode.ASK, mode.current());
    assertTrue(result.message().contains("本轮仍在进行"));
  }

  @Test
  void editTurnExpiresWhenTurnEnds() {
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.EDIT_TURN);
    mode.beginTurn();

    assertEquals(AgentMode.EDIT_TURN, mode.current());
    mode.endTurn();
    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void idleEditTurnStaysUntilTheFollowingTurnEnds() {
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.EDIT_TURN);

    assertEquals(AgentMode.EDIT_TURN, mode.current());
    mode.beginTurn();
    assertEquals(AgentMode.EDIT_TURN, mode.current());
  }

  @Test
  void leavePlanReturnsToModeBeforePlan() {
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.ASK_ALL);
    mode.switchIdle(AgentMode.PLAN);

    ModeChangeResult result = mode.leavePlan();

    assertTrue(result.changed());
    assertEquals(AgentMode.ASK_ALL, mode.current());
  }

  @Test
  void restoreTreatsExpiredEditTurnAsAsk() {
    ModeController mode = new ModeController();

    mode.restore(AgentMode.EDIT_TURN, AgentMode.PLAN);

    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void allowAllEditsThisTurnCanSwitchDuringTurn() {
    ModeController mode = new ModeController();
    mode.beginTurn();

    ModeChangeResult result = mode.allowAllEditsThisTurn();

    assertTrue(result.changed());
    assertEquals(AgentMode.EDIT_TURN, mode.current());
  }
}
