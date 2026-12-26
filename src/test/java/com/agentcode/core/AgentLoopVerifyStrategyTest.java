package com.agentcode.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.context.RepoMapService;
import com.agentcode.evaluation.SessionStrategyState;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopVerifyStrategyTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void failedVerifyEntersNextTurnPromptAndDoesNotCountAsToolFailure() throws Exception {
    Path cwd = failingMavenWorkspace();
    SessionStrategyState strategy = SessionStrategyState.inMemory("loop-verify");
    List<String> prompts = new ArrayList<>();
    AgentLoop loop = loop(cwd, new WriteStopThenIdleModel(prompts), strategy);

    loop.runTurn(List.of(
        new ChatMessage.SystemMessage("stale"),
        new ChatMessage.UserMessage("改 hello.txt")));

    assertEquals(0, strategy.consecutiveToolFailures());
    assertTrue(strategy.noticeForIdle().display().contains("改后验证失败"), strategy.noticeForIdle().display());

    loop.runTurn(List.of(
        new ChatMessage.SystemMessage("stale"),
        new ChatMessage.UserMessage("继续看一下")));

    String nextPrompt = prompts.getLast();
    assertTrue(nextPrompt.contains("上一轮改后验证失败"), nextPrompt);
    assertTrue(nextPrompt.contains("FAILURE") || nextPrompt.contains("测试失败"), nextPrompt);
  }

  private static AgentLoop loop(Path cwd, ModelAdapter model, SessionStrategyState strategy) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-verify-strategy", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    TestRunStore store = new TestRunStore();
    AgentLoop loop = new AgentLoop(
        model,
        DefaultTools.create(),
        new ToolContext(cwd, permissions)
            .withFileReviewPrompt(request -> FileReviewDecision.accept())
            .withTestRunStore(store),
        8);
    loop.setTestRunStore(store);
    loop.setVerifyAfterEdit(true);
    loop.setPromptAssembler(new SystemPromptAssembler(new RepoMapService()));
    loop.setSessionStrategyState(strategy);
    return loop;
  }

  private static Path failingMavenWorkspace() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-verify-strategy");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");
    Path mvnw = cwd.resolve("mvnw");
    Files.writeString(mvnw, """
        #!/bin/sh
        echo 'Tests run: 1, Failures: 1'
        echo 'FAILURE expected'
        exit 1
        """);
    Files.setPosixFilePermissions(mvnw, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));
    return cwd;
  }

  private static final class WriteStopThenIdleModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> prompts;

    private WriteStopThenIdleModel(List<String> prompts) {
      this.prompts = prompts;
    }

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      ChatMessage first = messages.getFirst();
      prompts.add(first instanceof ChatMessage.SystemMessage system ? system.content() : "");
      String lastUser = messages.stream()
          .filter(ChatMessage.UserMessage.class::isInstance)
          .map(ChatMessage.UserMessage.class::cast)
          .map(ChatMessage.UserMessage::content)
          .reduce((firstUser, second) -> second)
          .orElse("");
      if (lastUser.contains("验证失败") || lastUser.contains("继续看一下")) {
        return new AgentStep.AssistantStep("先停", AgentStep.Kind.FINAL, null);
      }
      int call = calls.incrementAndGet();
      if (call == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "write_file",
                MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"))),
            "准备改文件",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("已经改完", AgentStep.Kind.FINAL, null);
    }
  }
}
