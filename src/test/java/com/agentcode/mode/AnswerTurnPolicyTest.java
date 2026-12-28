package com.agentcode.mode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerTurnPolicyTest {
  @Test
  void answerTurnAllowsReadToolsAndRejectsWritesCommandsAndWeb() {
    assertTrue(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "read_file", false));
    assertTrue(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "grep_files", false));
    assertTrue(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "read_mcp_resource", false));
    assertFalse(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "write_file", false));
    assertFalse(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "run_command", false));
    assertFalse(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "web_search", false));
    assertFalse(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "web_fetch", false));
    assertFalse(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "mcp_demo_echo", false));
    assertTrue(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "mcp_demo_peek", true));
  }

  @Test
  void planAnswerTurnStillAllowsPresentPlan() {
    assertTrue(ToolAccessPolicy.allows(AgentMode.PLAN, TurnIntent.ANSWER, "present_plan", false));
    assertFalse(ToolAccessPolicy.allows(AgentMode.PLAN, TurnIntent.ANSWER, "mcp_demo_peek", true));
  }

  @Test
  void readonlyWorkTurnStillAllowsWeb() {
    assertTrue(ToolAccessPolicy.allows(AgentMode.READONLY, TurnIntent.WORK, "web_fetch", false));
    assertTrue(ToolAccessPolicy.allows(AgentMode.READONLY, "web_search"));
  }
}
