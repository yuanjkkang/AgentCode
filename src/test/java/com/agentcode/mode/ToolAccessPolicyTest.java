package com.agentcode.mode;

import com.agentcode.tools.DefaultTools;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolAccessPolicyTest {
  @Test
  void planModeHidesWriteAndCommandTools() {
    var tools = DefaultTools.create();

    Set<String> visible = ToolAccessPolicy.visibleTools(AgentMode.PLAN, tools.list()).stream()
        .map(tool -> tool.name())
        .collect(Collectors.toSet());

    assertTrue(visible.contains("read_file"));
    assertTrue(visible.contains("grep_files"));
    assertFalse(visible.contains("write_file"));
    assertFalse(visible.contains("edit_file"));
    assertFalse(visible.contains("run_command"));
    assertFalse(visible.contains("background_tasks"));
    assertFalse(visible.contains("undo"));
    assertFalse(visible.contains("checkpoint_restore"));
  }

  @Test
  void readonlyModeDoesNotExposePresentPlan() {
    var tools = DefaultTools.create();

    List<String> visible = ToolAccessPolicy.visibleTools(AgentMode.READONLY, tools.list()).stream()
        .map(tool -> tool.name())
        .toList();

    assertFalse(visible.contains("present_plan"));
    assertTrue(visible.contains("read_file"));
  }

  @Test
  void planAndReadonlyKeepExplore() {
    var tools = DefaultTools.create(
        com.agentcode.tools.WorkspaceServices.createDefault(),
        null,
        new com.agentcode.tools.ExploreTool(new com.agentcode.subagent.SubagentRunner(
            new com.agentcode.model.MockModelAdapter(), 4)));

    assertTrue(ToolAccessPolicy.allows(AgentMode.PLAN, "explore"));
    assertTrue(ToolAccessPolicy.allows(AgentMode.READONLY, "explore"));
    assertTrue(ToolAccessPolicy.visibleTools(AgentMode.PLAN, tools.list()).stream()
        .anyMatch(tool -> "explore".equals(tool.name())));
  }

  @Test
  void askModeKeepsWriteAndCommandTools() {
    var tools = DefaultTools.create();

    Set<String> visible = ToolAccessPolicy.visibleTools(AgentMode.ASK, tools.list()).stream()
        .map(tool -> tool.name())
        .collect(Collectors.toSet());

    assertTrue(visible.contains("write_file"));
    assertTrue(visible.contains("run_command"));
  }
}
