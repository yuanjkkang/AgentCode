package com.agentcode.tool;

import com.agentcode.permissions.PermissionManager;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolContextHeadlessTest {
  @Test
  void withTurnIdKeepsHeadlessFlag() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-context");
    ToolContext context = new ToolContext(cwd, new PermissionManager(cwd)).withHeadless(true);

    assertTrue(context.withTurnId("turn-1").headless());
    assertTrue(context.withToolCallId("call-1").headless());
    var store = new com.agentcode.tool.TestRunStore();
    assertEquals(store, context.withTestRunStore(store).withTurnId("turn-1").testRunStore());
    var hooks = new com.agentcode.hooks.HookService();
    assertEquals(hooks, context.withHookService(hooks).withTurnId("turn-1").hookService());
    assertTrue(context.withSupportsImages(true).withTurnId("turn-1").supportsImages());
    assertEquals(4, context.withMaxSteps(4).withTurnId("turn-1").maxSteps());
  }

  @Test
  void defaultContextIsNotHeadless() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-default");
    ToolContext context = new ToolContext(cwd, new PermissionManager(cwd));

    assertFalse(context.headless());
  }
}
