package com.agentcode.mode;

import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AskAllCommandTest {
  @Test
  void askAllPromptsEvenForSafeCommands() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-ask-all");
    AtomicInteger asks = new AtomicInteger();
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.ASK_ALL);
    PermissionManager permissions = new PermissionManager(cwd,
        new PermissionStore(Files.createTempFile("permissions-ask-all", ".json")),
        request -> PermissionDecision.ALLOW_ONCE, mode,
        request -> {
          asks.incrementAndGet();
          return com.agentcode.permissions.CommandApprovalDecision.allowCommand();
        }, null);

    assertTrue(permissions.canRun("git", List.of("status")));
    assertTrue(permissions.authorizeCommand("git", List.of("status")).allowed());
    assertEquals(1, asks.get());
  }

  @Test
  void askModeStillSkipsSafeCommands() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-ask-safe");
    AtomicInteger asks = new AtomicInteger();
    ModeController mode = new ModeController();
    PermissionManager permissions = new PermissionManager(cwd,
        new PermissionStore(Files.createTempFile("permissions-ask-safe", ".json")),
        request -> {
          asks.incrementAndGet();
          return PermissionDecision.DENY_ONCE;
        }, mode);

    assertTrue(permissions.canRun("git", List.of("status")));
    assertTrue(permissions.authorizeCommand("git", List.of("status")).allowed());
    assertEquals(0, asks.get());
  }
}
