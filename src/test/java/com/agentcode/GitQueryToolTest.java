package com.agentcode;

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

class GitQueryToolTest {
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
  void nonGitDirectoryReturnsExplanationWithoutFailingTheTurn() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-git-query-nongit");
    var result = DefaultTools.create().execute("git_status", MAPPER.createObjectNode(), context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("Not a git repository"), result.output());
  }

  @Test
  void statusDiffAndLogReturnStableReadOnlyOutput() throws Exception {
    assumeTrue(gitAvailable, "git not available on PATH");
    Path cwd = Files.createTempDirectory("agentcode-git-query-repo");
    initRepo(cwd);
    Files.writeString(cwd.resolve("tracked.txt"), "hello\n");
    git(cwd, "add", "tracked.txt");
    git(cwd, "commit", "-m", "add tracked");
    Files.writeString(cwd.resolve("tracked.txt"), "hello world\n");
    Files.writeString(cwd.resolve("staged.txt"), "staged\n");
    git(cwd, "add", "staged.txt");

    var tools = DefaultTools.create();
    var status = tools.execute("git_status", MAPPER.createObjectNode(), context(cwd));
    assertTrue(status.ok(), status.output());
    assertTrue(status.output().contains("branch:"), status.output());
    assertTrue(status.output().contains("tracked.txt"), status.output());
    assertTrue(status.output().contains("staged.txt"), status.output());

    var unstaged = tools.execute("git_diff", MAPPER.createObjectNode(), context(cwd));
    assertTrue(unstaged.ok(), unstaged.output());
    assertTrue(unstaged.output().contains("hello world"), unstaged.output());
    assertFalse(unstaged.output().contains("staged.txt"), unstaged.output());

    var staged = tools.execute("git_diff", MAPPER.createObjectNode().put("staged", true), context(cwd));
    assertTrue(staged.ok(), staged.output());
    assertTrue(staged.output().contains("staged.txt"), staged.output());

    var log = tools.execute("git_log", MAPPER.createObjectNode(), context(cwd));
    assertTrue(log.ok(), log.output());
    assertTrue(log.output().contains("add tracked"), log.output());
  }

  @Test
  void gitQueriesDoNotChangeTheIndex() throws Exception {
    assumeTrue(gitAvailable, "git not available on PATH");
    Path cwd = Files.createTempDirectory("agentcode-git-query-index");
    initRepo(cwd);
    Files.writeString(cwd.resolve("keep.txt"), "keep\n");
    git(cwd, "add", "keep.txt");
    String before = gitOutput(cwd, "diff", "--cached", "--name-only");

    var tools = DefaultTools.create();
    tools.execute("git_status", MAPPER.createObjectNode(), context(cwd));
    tools.execute("git_diff", MAPPER.createObjectNode().put("staged", true), context(cwd));
    tools.execute("git_log", MAPPER.createObjectNode(), context(cwd));

    assertTrue(before.contains("keep.txt"), before);
    assertTrue(gitOutput(cwd, "diff", "--cached", "--name-only").contains("keep.txt"));
  }

  @Test
  void longDiffIsTruncatedAtFourHundredLines() throws Exception {
    assumeTrue(gitAvailable, "git not available on PATH");
    Path cwd = Files.createTempDirectory("agentcode-git-query-truncate");
    initRepo(cwd);
    Files.writeString(cwd.resolve("big.txt"), "base\n");
    git(cwd, "add", "big.txt");
    git(cwd, "commit", "-m", "base");
    StringBuilder content = new StringBuilder();
    for (int i = 0; i < 450; i++) {
      content.append("line-").append(i).append('\n');
    }
    Files.writeString(cwd.resolve("big.txt"), content.toString());

    var result = DefaultTools.create().execute("git_diff", MAPPER.createObjectNode(), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("[truncated: showing 400 of"), result.output());
    assertTrue(result.output().contains("Narrow to a single file"), result.output());
  }

  private static void initRepo(Path cwd) throws Exception {
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    git(cwd, "add", "README.md");
    git(cwd, "commit", "-m", "initial");
  }

  private static void git(Path cwd, String... args) throws Exception {
    gitOutput(cwd, args);
  }

  private static String gitOutput(Path cwd, String... args) throws Exception {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    Process process = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes());
    if (process.waitFor() != 0) {
      throw new IllegalStateException(output);
    }
    return output;
  }

  private static ToolContext context(Path cwd) throws Exception {
    return new ToolContext(cwd, new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-git-query", ".json")),
        request -> PermissionDecision.ALLOW_ONCE));
  }
}
