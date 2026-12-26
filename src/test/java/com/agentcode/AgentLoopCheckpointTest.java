package com.agentcode;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.ChatMessage;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AgentLoopCheckpointTest {
  private static boolean gitAvailable;

  @BeforeAll
  static void checkGitAvailable() {
    try {
      ProcessBuilder pb = new ProcessBuilder("git", "--version");
      pb.redirectErrorStream(true);
      Process p = pb.start();
      p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
      gitAvailable = p.exitValue() == 0;
    } catch (Exception e) {
      gitAvailable = false;
    }
  }

  @Test
  void twoTurnsCreateTwoCheckpointsWhenServiceIsInjected() throws Exception {
    assumeTrue(gitAvailable, "git not available on PATH");
    Path cwd = Files.createTempDirectory("agentcode-loop-checkpoint");
    try {
      runGit(cwd, "init");
      Files.writeString(cwd.resolve("readme.txt"), "hello");
      runGit(cwd, "add", "-A");
      runGit(cwd, "commit", "-m", "initial");

      GitCheckpointService checkpoints = new GitCheckpointService();
      AgentLoop loop = new AgentLoop(
          new MockModelAdapter(),
          DefaultTools.create(),
          new ToolContext(cwd, new PermissionManager(cwd)),
          4);
      loop.setCheckpointService(checkpoints);

      List<ChatMessage> messages = new ArrayList<>();
      messages.add(new ChatMessage.SystemMessage("test"));
      messages.add(new ChatMessage.UserMessage("first turn"));
      messages = new ArrayList<>(loop.runTurn(messages));
      messages.add(new ChatMessage.UserMessage("second turn"));
      loop.runTurn(messages);

      assertEquals(2, checkpoints.listCheckpoints(cwd).size());
    } finally {
      deleteRecursively(cwd);
    }
  }

  @Test
  void nonGitDirectoryStillCompletesTurnWhenCheckpointServiceIsInjected() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-nongit");
    try {
      AgentLoop loop = new AgentLoop(
          new MockModelAdapter(),
          DefaultTools.create(),
          new ToolContext(cwd, new PermissionManager(cwd)),
          4);
      loop.setCheckpointService(new GitCheckpointService());

      List<ChatMessage> messages = new ArrayList<>();
      messages.add(new ChatMessage.SystemMessage("test"));
      messages.add(new ChatMessage.UserMessage("hello"));
      List<ChatMessage> result = loop.runTurn(messages);

      assertTrue(result.stream().anyMatch(ChatMessage.AssistantMessage.class::isInstance));
    } finally {
      deleteRecursively(cwd);
    }
  }

  private static void runGit(Path cwd, String... args) throws Exception {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    Process process = new ProcessBuilder(command).directory(cwd.toFile()).start();
    process.waitFor();
  }

  private static void deleteRecursively(Path root) throws Exception {
    if (!Files.exists(root)) return;
    try (var paths = Files.walk(root)) {
      paths.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
        try {
          Files.deleteIfExists(path);
        } catch (Exception ignored) {
        }
      });
    }
  }
}
