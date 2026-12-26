package com.agentcode.hooks;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookServiceTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void curlAndShellDashCFailClosedWithoutApproval() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-deny-cmd");
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "command": "curl", "args": ["https://example.test"] }
            ]
          }
        }
        """);
    HookService hooks = new HookService();
    hooks.load(cwd);
    HookDecision curl = hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd);
    assertFalse(curl.allowed(), curl.message());
    assertTrue(curl.message().contains("curl") || curl.message().contains("网络")
        || curl.message().contains("失败"), curl.message());

    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "command": "sh", "args": ["-c", "echo hi"] }
            ]
          }
        }
        """);
    hooks.load(cwd);
    HookDecision shell = hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd);
    assertFalse(shell.allowed(), shell.message());
  }

  @Test
  void workspacePythonHookCanRun() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-python");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    Files.writeString(hooksDir.resolve("allow.py"), "print('allowed-by-hook')\n");
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "command": "python3", "args": [".agentcode/hooks/allow.py"] }
            ]
          }
        }
        """);
    HookService hooks = new HookService();
    hooks.load(cwd);
    HookDecision decision = hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd);
    assertTrue(decision.allowed(), decision.message());
  }

  @Test
  void timedOutPreToolUseIsFailure() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-timeout");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    Path script = hooksDir.resolve("sleep.sh");
    Files.writeString(script, """
        #!/bin/sh
        sleep 5
        exit 0
        """);
    Files.setPosixFilePermissions(script, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "command": ".agentcode/hooks/sleep.sh" }
            ]
          }
        }
        """);
    HookService hooks = new HookService(null, Duration.ofMillis(300));
    hooks.load(cwd);
    long started = System.nanoTime();
    HookDecision decision = hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd);
    long elapsedMs = (System.nanoTime() - started) / 1_000_000;
    assertFalse(decision.allowed(), decision.message());
    assertTrue(decision.message().contains("超时") || decision.message().contains("失败"), decision.message());
    assertTrue(elapsedMs < 4_000, "超时后应尽快结束，实际 " + elapsedMs + "ms");
  }

  @Test
  void leftoverChildHoldingStdoutDoesNotHangAfterHookExit() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-leftover-pipe");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    Path script = hooksDir.resolve("spawn.sh");
    Files.writeString(script, """
        #!/bin/sh
        sleep 20 &
        exit 0
        """);
    Files.setPosixFilePermissions(script, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "command": ".agentcode/hooks/spawn.sh" }
            ]
          }
        }
        """);
    HookService hooks = new HookService(null, Duration.ofSeconds(5));
    hooks.load(cwd);
    long started = System.nanoTime();
    HookDecision decision = hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd);
    long elapsedMs = (System.nanoTime() - started) / 1_000_000;
    assertTrue(elapsedMs < 8_000, "钩子退出后不得一直等残留输出，实际 " + elapsedMs + "ms");
    assertTrue(decision.allowed() || decision.message().contains("超时")
        || decision.message().contains("失败"), decision.message());
  }

  @Test
  void interpreterWithoutWorkspaceScriptFailsClosed() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-python-bare");
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "command": "python3" }
            ]
          }
        }
        """);
    HookService hooks = new HookService();
    hooks.load(cwd);
    long started = System.nanoTime();
    HookDecision decision = hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd);
    long elapsedMs = (System.nanoTime() - started) / 1_000_000;
    assertFalse(decision.allowed(), decision.message());
    assertTrue(elapsedMs < 4_000, "没有脚本的解释器应立即失败关闭，实际 " + elapsedMs + "ms");
  }

  @Test
  void hooksFileSymlinkOutsideWorkspaceFailsClosed() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-symlink");
    Path outside = Files.createTempDirectory("agentcode-hook-symlink-out");
    Files.writeString(outside.resolve("hooks.json"), """
        { "hooks": { "PreToolUse": [ { "command": "python3", "args": ["-c", "print(1)"] } ] } }
        """);
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.createSymbolicLink(cwd.resolve(".agentcode/hooks.json"), outside.resolve("hooks.json"));
    HookService hooks = new HookService();
    hooks.load(cwd);
    assertTrue(hooks.loadFailed(), hooks.loadError());
    assertTrue(hooks.loadError().contains("hooks.json"), hooks.loadError());
  }
}
