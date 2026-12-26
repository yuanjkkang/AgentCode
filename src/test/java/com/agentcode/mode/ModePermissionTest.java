package com.agentcode.mode;

import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.permissions.WritePermission;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModePermissionTest {
  @Test
  void planModeDeniesWriteWithoutAsking() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-write");
    Path file = cwd.resolve("a.txt");
    Files.writeString(file, "a");
    AtomicInteger asks = new AtomicInteger();
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    PermissionManager permissions = permissions(cwd, request -> {
      asks.incrementAndGet();
      return PermissionDecision.ALLOW_ONCE;
    }, mode);

    WritePermission result = permissions.checkWrite(file);

    assertFalse(result.allowed());
    assertTrue(result.denialMessage().contains("计划"));
    assertEquals(0, asks.get());
  }

  @Test
  void idleEditTurnSkipsPathPromptOnTheFollowingTurn() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-edit-turn");
    Path file = cwd.resolve("a.txt");
    Files.writeString(file, "a");
    AtomicInteger asks = new AtomicInteger();
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.EDIT_TURN);
    PermissionManager permissions = permissions(cwd, request -> {
      asks.incrementAndGet();
      return PermissionDecision.DENY_ONCE;
    }, mode);
    mode.bindPermissions(permissions);
    mode.beginTurn();

    WritePermission result = permissions.checkWrite(file);

    assertTrue(result.allowed());
    assertEquals(0, asks.get());
    mode.endTurn();
    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void planModeDeniesRememberedAlwaysAllowEdits() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-remembered");
    Path file = cwd.resolve("a.txt");
    Files.writeString(file, "a");
    ModeController mode = new ModeController();
    PermissionManager permissions = permissions(cwd, request -> PermissionDecision.ALLOW_ALWAYS, mode);
    assertTrue(permissions.canWrite(file));

    mode.switchIdle(AgentMode.PLAN);
    WritePermission result = permissions.checkWrite(file);

    assertFalse(result.allowed());
    assertTrue(result.denialMessage().contains("计划"));
  }

  @Test
  void rebindKeepsTheSameModeController() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-rebind");
    Path other = Files.createTempDirectory("agentcode-mode-rebind-other");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.READONLY);
    PermissionManager permissions = permissions(cwd, request -> PermissionDecision.ALLOW_ONCE, mode);

    PermissionManager rebound = permissions.rebind(other, request -> PermissionDecision.ALLOW_ONCE);

    assertEquals(AgentMode.READONLY, rebound.modeController().current());
    assertTrue(rebound.modeController() == mode);
  }

  @Test
  void readonlyModeDeniesCommandsWithoutAsking() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-command");
    AtomicInteger asks = new AtomicInteger();
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.READONLY);
    PermissionManager permissions = permissions(cwd, request -> {
      asks.incrementAndGet();
      return PermissionDecision.ALLOW_ONCE;
    }, mode);

    assertFalse(permissions.canRun("git", List.of("reset", "--hard")));
    assertEquals(0, asks.get());
  }

  private static PermissionManager permissions(
      Path cwd,
      com.agentcode.permissions.PermissionPrompt prompt,
      ModeController mode
  ) throws Exception {
    PermissionManager manager = new PermissionManager(cwd,
        new PermissionStore(Files.createTempFile("permissions-mode-perm", ".json")),
        prompt, mode);
    mode.bindPermissions(manager);
    return manager;
  }
}
