package com.agentcode.command;

import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModeCommandsTest {
  @Test
  void modeWithoutArgumentListsFiveChineseNames() {
    ModeController mode = new ModeController();

    String text = ModeCommands.handle("/mode", mode);

    assertTrue(text.contains("计划"));
    assertTrue(text.contains("只读"));
    assertTrue(text.contains("改前询问"));
    assertTrue(text.contains("本轮允许编辑"));
    assertTrue(text.contains("全部询问"));
    assertTrue(text.contains("/mode plan"));
    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void planAndActSwitchWhenIdle() {
    ModeController mode = new ModeController();

    ModeCommands.handle("/plan", mode);
    assertEquals(AgentMode.PLAN, mode.current());
    ModeCommands.handle("/act", mode);
    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void modeSwitchDuringTurnIsRejected() {
    ModeController mode = new ModeController();
    mode.beginTurn();

    String text = ModeCommands.handle("/mode readonly", mode);

    assertEquals(AgentMode.ASK, mode.current());
    assertTrue(text.contains("本轮仍在进行"));
  }
}
