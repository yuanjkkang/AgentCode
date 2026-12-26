package com.agentcode.mode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.AcceptingFileReviewPrompt;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModeToolExecutionTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void planModeRejectsWriteAndCommandWithoutChangingFiles() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-plan");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    PermissionManager permissions = allowing(cwd);
    ToolContext context = new ToolContext(cwd, permissions)
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE)
        .withModeController(mode);

    var write = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"),
        context);
    var command = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "echo hi"),
        context);

    assertFalse(write.ok());
    assertTrue(write.output().contains("计划"));
    assertTrue(write.output().contains("/act"));
    assertFalse(command.ok());
    assertTrue(command.output().contains("计划"));
    assertTrue(Files.readString(cwd.resolve("note.txt")).equals("keep"));
  }

  @Test
  void readonlyModeRejectsWriteAndTellsUserToSwitchToAsk() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-readonly");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.READONLY);
    ToolContext context = new ToolContext(cwd, allowing(cwd))
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE)
        .withModeController(mode);

    var write = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"),
        context);

    assertFalse(write.ok());
    assertTrue(write.output().contains("只读"));
    assertTrue(write.output().contains("改前询问"));
    assertFalse(Files.exists(cwd.resolve("note.txt")));
  }

  private static PermissionManager allowing(Path cwd) throws Exception {
    return new PermissionManager(cwd,
        new PermissionStore(Files.createTempFile("permissions-mode", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE);
  }
}
