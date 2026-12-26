package com.agentcode.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.VerificationOutcome;
import com.agentcode.tool.VerificationStatus;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopVerifyTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void successfulEditWithoutModelTestRunsInferredVerify() throws Exception {
    Path cwd = mavenWorkspace("agentcode-verify-auto", true);
    List<VerificationOutcome> outcomes = new ArrayList<>();
    TestRunStore store = new TestRunStore();
    AgentLoop loop = loop(cwd, new WriteThenStopModel(), store, outcomes, null);

    loop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));

    assertEquals(1, outcomes.size(), outcomes.toString());
    assertEquals(VerificationStatus.PASSED, outcomes.getFirst().status());
    assertEquals(1, store.thisTurn().size());
    assertEquals("1", Files.readString(cwd.resolve("verify-count.txt")).trim());
  }

  @Test
  void modelTestAfterLastEditIsReusedWithoutSecondRun() throws Exception {
    Path cwd = mavenWorkspace("agentcode-verify-reuse", true);
    List<VerificationOutcome> outcomes = new ArrayList<>();
    TestRunStore store = new TestRunStore();
    AgentLoop loop = loop(cwd, new WriteThenModelTestModel(), store, outcomes, null);

    loop.runTurn(List.of(new ChatMessage.UserMessage("改完自己跑测试")));

    assertEquals("1", Files.readString(cwd.resolve("verify-count.txt")).trim());
    assertEquals(1, store.thisTurn().size());
    assertFalse(outcomes.isEmpty());
    assertEquals(VerificationStatus.PASSED, outcomes.getLast().status());
  }

  @Test
  void planAndReadonlyModesDoNotVerify() throws Exception {
    Path cwd = mavenWorkspace("agentcode-verify-plan", true);
    Files.writeString(cwd.resolve("hello.txt"), "before");
    List<VerificationOutcome> outcomes = new ArrayList<>();
    ModeController plan = new ModeController();
    plan.restore(AgentMode.PLAN, AgentMode.ASK);
    AgentLoop planLoop = loop(cwd, new WriteThenStopModel(), new TestRunStore(), outcomes, plan);
    planLoop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));
    assertTrue(outcomes.isEmpty(), outcomes.toString());
    assertFalse(Files.exists(cwd.resolve("verify-count.txt")));

    ModeController readonly = new ModeController();
    readonly.restore(AgentMode.READONLY, AgentMode.ASK);
    AgentLoop readonlyLoop = loop(cwd, new WriteThenStopModel(), new TestRunStore(), outcomes, readonly);
    readonlyLoop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));
    assertTrue(outcomes.isEmpty(), outcomes.toString());
  }

  @Test
  void ambiguousCommandsSkipWithoutRunning() throws Exception {
    Path cwd = mavenWorkspace("agentcode-verify-skip", true);
    Files.writeString(cwd.resolve("package.json"), "{\"scripts\":{\"test\":\"jest\"}}");
    List<VerificationOutcome> outcomes = new ArrayList<>();
    AgentLoop loop = loop(cwd, new WriteThenStopModel(), new TestRunStore(), outcomes, null);

    loop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));

    assertEquals(1, outcomes.size());
    assertEquals(VerificationStatus.SKIPPED, outcomes.getFirst().status());
    assertTrue(outcomes.getFirst().display().contains("不唯一")
        || outcomes.getFirst().reason().contains("不唯一"), outcomes.getFirst().display());
    assertFalse(Files.exists(cwd.resolve("verify-count.txt")));
  }

  @Test
  void failedVerifyContinuesTurnAndDoesNotRerunUntilAnotherEdit() throws Exception {
    Path cwd = mavenWorkspace("agentcode-verify-fail-continue", false);
    List<VerificationOutcome> outcomes = new ArrayList<>();
    FailThenStopModel model = new FailThenStopModel();
    AgentLoop loop = loop(cwd, model, new TestRunStore(), outcomes, null);

    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));

    assertTrue(outcomes.stream().anyMatch(item -> item.status() == VerificationStatus.FAILED), outcomes.toString());
    assertTrue(messages.stream().anyMatch(message ->
        message instanceof ChatMessage.UserMessage user
            && user.content() != null
            && user.content().contains("验证失败")), messages.toString());
    assertEquals("1", Files.readString(cwd.resolve("verify-count.txt")).trim());
    assertTrue(model.sawFailureSummary);
  }

  @Test
  void missingVerifyCommandIsSkippedNotFailed() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-verify-missing");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    List<VerificationOutcome> outcomes = new ArrayList<>();
    AgentLoop loop = loop(cwd, new WriteThenStopModel(), new TestRunStore(), outcomes, null);

    loop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));

    assertEquals(1, outcomes.size());
    assertEquals(VerificationStatus.SKIPPED, outcomes.getFirst().status());
    assertFalse(outcomes.getFirst().display().contains("验证失败"), outcomes.getFirst().display());
  }

  private static AgentLoop loop(
      Path cwd,
      ModelAdapter model,
      TestRunStore store,
      List<VerificationOutcome> outcomes,
      ModeController mode
  ) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-verify", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    if (mode != null) {
      permissions = permissions.rebind(cwd, request -> PermissionDecision.ALLOW_ONCE, mode, null, null);
      mode.bindPermissions(permissions);
    }
    ToolContext context = new ToolContext(cwd, permissions)
        .withFileReviewPrompt(request -> FileReviewDecision.accept())
        .withTestRunStore(store);
    if (mode != null) context = context.withModeController(mode);
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(), context, 8, new AgentLoopListener() {
      @Override
      public void onVerifyResult(VerificationOutcome outcome) {
        outcomes.add(outcome);
      }
    }, 200_000);
    loop.setTestRunStore(store);
    loop.setVerifyAfterEdit(true);
    return loop;
  }

  private static Path mavenWorkspace(String prefix, boolean pass) throws Exception {
    Path cwd = Files.createTempDirectory(prefix);
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");
    Path mvnw = cwd.resolve("mvnw");
    Files.writeString(mvnw, pass ? """
        #!/bin/sh
        count=0
        if [ -f verify-count.txt ]; then count=$(cat verify-count.txt); fi
        echo $((count + 1)) > verify-count.txt
        echo 'Tests run: 1, Failures: 0'
        exit 0
        """ : """
        #!/bin/sh
        count=0
        if [ -f verify-count.txt ]; then count=$(cat verify-count.txt); fi
        echo $((count + 1)) > verify-count.txt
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

  private static final class WriteThenStopModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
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

  private static final class WriteThenModelTestModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      int call = calls.incrementAndGet();
      if (call == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "write_file",
                MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"))),
            "准备改文件",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      if (call == 2) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "run_command",
                MAPPER.createObjectNode().put("command", "./mvnw test"))),
            "自己跑测试",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("测试已跑", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class FailThenStopModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();
    private boolean sawFailureSummary;

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      boolean failureBack = messages.stream().anyMatch(message ->
          message instanceof ChatMessage.UserMessage user
              && user.content() != null
              && user.content().contains("验证失败"));
      if (failureBack) {
        sawFailureSummary = true;
        return new AgentStep.AssistantStep("先停在这里", AgentStep.Kind.FINAL, null);
      }
      if (calls.incrementAndGet() == 1) {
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
