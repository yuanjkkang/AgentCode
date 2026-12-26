package com.agentcode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolResult;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AskUserHeadlessTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void headlessAskUserDoesNotPauseTurn() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-ask-headless");
    ToolResult result = new AskUserTool().run(
        MAPPER.createObjectNode().put("question", "要继续吗？"),
        new ToolContext(cwd, new PermissionManager(cwd)).withHeadless(true));

    assertFalse(result.ok(), result.output());
    assertFalse(result.awaitUser());
    assertTrue(result.output().contains("无头"), result.output());
  }

  @Test
  void interactiveAskUserStillPausesTurn() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-ask-interactive");
    ToolResult result = new AskUserTool().run(
        MAPPER.createObjectNode().put("question", "要继续吗？"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(result.awaitUser());
  }
}
