package com.agentcode;

import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionKind;
import com.agentcode.permissions.PermissionPrompt;
import com.agentcode.permissions.PermissionRequest;
import com.agentcode.permissions.PermissionResponse;
import com.agentcode.permissions.PermissionStore;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionManagerTest {
  @Test
  void blocksKnownDangerousCommands() throws Exception {
    PermissionManager permissions = new PermissionManager(Path.of("").toAbsolutePath(),
        new PermissionStore(Files.createTempFile("permissions", ".json")),
        request -> PermissionDecision.DENY_ONCE);

    assertTrue(permissions.canRun("git", List.of("reset", "--hard")));
    assertFalse(permissions.authorizeCommand("git", List.of("reset", "--hard")).allowed());
    assertFalse(permissions.authorizeCommand("npm", List.of("publish")).allowed());
    assertTrue(permissions.canRun("git", List.of("status")));
    assertTrue(permissions.authorizeCommand("git", List.of("status")).allowed());
  }

  @Test
  void blocksDangerousCommandsInvokedViaAbsoluteExecutablePath() throws Exception {
    PermissionManager permissions = new PermissionManager(Path.of("").toAbsolutePath(),
        new PermissionStore(Files.createTempFile("permissions-abs-command", ".json")),
        request -> PermissionDecision.DENY_ONCE);

    assertFalse(permissions.authorizeCommand("C:/Windows/System32/WindowsPowerShell/v1.0/powershell.exe",
        List.of("-Command", "Remove-Item test.txt")).allowed());
    assertFalse(permissions.authorizeCommand("/usr/bin/bash", List.of("-c", "rm -rf /tmp/test")).allowed());
  }

  @Test
  void canPersistAllowedCommandDecision() throws Exception {
    Path storePath = Files.createTempFile("permissions-persist", ".json");
    Path cwd = Path.of("").toAbsolutePath();
    PermissionStore store = new PermissionStore(storePath);
    PermissionStore.Data data = new PermissionStore.Data();
    data.allowedCommandPatterns.add("git reset --hard");
    store.write(data);

    PermissionManager second = new PermissionManager(cwd, new PermissionStore(storePath),
        request -> PermissionDecision.DENY_ONCE);

    assertTrue(second.authorizeCommand("git", List.of("reset", "--hard")).allowed());
  }

  @Test
  void capturesDenyWithFeedbackForNextToolResult() throws Exception {
    PermissionManager permissions = new PermissionManager(Path.of("").toAbsolutePath(),
        new PermissionStore(Files.createTempFile("permissions-feedback", ".json")),
        request -> PermissionDecision.DENY_ONCE,
        null,
        request -> com.agentcode.permissions.CommandApprovalDecision.deny(),
        null);

    assertFalse(permissions.authorizeCommand("git", List.of("reset", "--hard")).allowed());
  }

  @Test
  void writeRequestUsesEditKind() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-permission-edit-kind");
    AtomicReference<PermissionRequest> seen = new AtomicReference<>();
    PermissionManager permissions = new PermissionManager(cwd,
        new PermissionStore(Files.createTempFile("permissions-edit-kind", ".json")),
        request -> {
          seen.set(request);
          return PermissionDecision.ALLOW_ONCE;
        });

    assertTrue(permissions.canWrite(cwd.resolve("notes.md")));
    assertEquals(PermissionKind.EDIT, seen.get().kind());
    assertEquals("edit", seen.get().kind().wireName());
  }

  @Test
  void defaultConsolePromptAllowsWorkspaceEditsWhenNoConsoleIsAvailable() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-permission-edit");
    PermissionManager permissions = new PermissionManager(cwd,
        new PermissionStore(Files.createTempFile("permissions-edit", ".json")),
        new com.agentcode.permissions.ConsolePermissionPrompt());

    assertTrue(permissions.canWrite(cwd.resolve("notes.md")));
    assertFalse(permissions.canWrite(cwd.resolve("..").resolve("outside.md")));
  }

  @Test
  void supportsWildcardCommandPermissionRules() throws Exception {
    Path storePath = Files.createTempFile("permissions-command-rules", ".json");
    PermissionStore store = new PermissionStore(storePath);
    PermissionStore.Data data = new PermissionStore.Data();
    data.allowedCommandPatterns.add("Bash(python scripts/*)");
    data.deniedCommandPatterns.add("Bash(git push --force*)");
    store.write(data);

    PermissionManager permissions = new PermissionManager(Path.of("").toAbsolutePath(), store,
        request -> PermissionDecision.DENY_ONCE);

    assertTrue(permissions.authorizeCommand("python", List.of("scripts/build.py")).allowed());
    assertFalse(permissions.canRun("git", List.of("push", "--force")));
  }

  @Test
  void supportsWildcardEditPermissionRules() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-permission-rules");
    Path storePath = Files.createTempFile("permissions-edit-rules", ".json");
    PermissionStore store = new PermissionStore(storePath);
    PermissionStore.Data data = new PermissionStore.Data();
    data.allowedEditPatterns.add("Edit(src/*.java)");
    data.deniedEditPatterns.add("Edit(src/Secret*)");
    store.write(data);

    PermissionManager permissions = new PermissionManager(cwd, store,
        request -> PermissionDecision.DENY_ONCE);

    assertTrue(permissions.canWrite(cwd.resolve("src").resolve("Main.java")));
    assertFalse(permissions.canWrite(cwd.resolve("src").resolve("Secret.java")));
    assertFalse(permissions.canWrite(cwd.resolve("README.md")));
  }

  @Test
  void describesPermissionStorageAndRuleCounts() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-permission-describe");
    Path storePath = Files.createTempFile("permissions-describe", ".json");
    PermissionStore store = new PermissionStore(storePath);
    PermissionStore.Data data = new PermissionStore.Data();
    data.allowedCommandPatterns.add("Bash(npm run *)");
    data.deniedEditPatterns.add("Edit(secret/*)");
    store.write(data);

    PermissionManager permissions = new PermissionManager(cwd, store,
        request -> PermissionDecision.DENY_ONCE);

    String description = permissions.describePermissions();
    assertTrue(description.contains(com.agentcode.fs.CanonicalPath.resolve(storePath).toString()));
    assertTrue(description.contains("workspace=" + com.agentcode.fs.CanonicalPath.resolve(cwd)));
    assertTrue(description.contains("allowedCommandPatterns=1"));
    assertTrue(description.contains("deniedEditPatterns=1"));
  }
}
