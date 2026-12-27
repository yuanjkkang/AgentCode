package com.agentcode.fs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PathRuleGitDiffTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static boolean gitAvailable;

  @BeforeAll
  static void checkGitAvailable() {
    try {
      Process process = new ProcessBuilder("git", "--version").redirectErrorStream(true).start();
      gitAvailable = process.waitFor() == 0;
    } catch (Exception ignored) {
      gitAvailable = false;
    }
  }

  @Test
  void gitDiffForEnvShowsProtectedWithoutContent() throws Exception {
    assumeTrue(gitAvailable, "git not available on PATH");
    Path cwd = Files.createTempDirectory("agentcode-path-rule-git-diff");
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    git(cwd, "add", "README.md");
    git(cwd, "commit", "-m", "initial");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");
    git(cwd, "add", ".env");
    git(cwd, "commit", "-m", "add env");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=changed-fake-secret\n");

    var tools = DefaultTools.create();
    var context = context(cwd);
    var named = tools.execute("git_diff", MAPPER.createObjectNode().put("path", ".env"), context);
    var all = tools.execute("git_diff", MAPPER.createObjectNode(), context);
    var status = tools.execute("git_status", MAPPER.createObjectNode(), context);

    assertTrue(named.ok(), named.output());
    assertTrue(named.output().contains("受保护"), named.output());
    assertFalse(named.output().contains("changed-fake-secret"), named.output());
    assertFalse(named.output().contains("SECRET_TOKEN"), named.output());
    assertTrue(all.ok(), all.output());
    assertTrue(all.output().contains("受保护"), all.output());
    assertFalse(all.output().contains("changed-fake-secret"), all.output());
    assertTrue(status.ok(), status.output());
    assertTrue(status.output().contains("受保护"), status.output());
    assertFalse(status.output().contains(".env"), status.output());
  }

  private static void git(Path cwd, String... args) throws Exception {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    Process process = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes());
    if (process.waitFor() != 0) throw new IllegalStateException(output);
  }

  private static ToolContext context(Path cwd) throws Exception {
    return new ToolContext(cwd, new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-path-rule-git", ".json")),
        request -> PermissionDecision.ALLOW_ONCE));
  }
}
