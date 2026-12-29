package com.agentcode.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.model.ModelAdapter;
import com.agentcode.tool.ToolDefinition;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeadlessRunnerTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void mockQuestionPrintsFinalTextAndExitsZero() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-qa");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("某个公开类在哪个包", null, "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertTrue(outcome.stdout().contains("Mock response"), outcome.stdout());
    assertTrue(outcome.stderr().contains(outcome.sessionId()), outcome.stderr());
    assertFalse(outcome.stdout().contains("[tool]"), outcome.stdout());
  }

  @Test
  void defaultModeDeniesWriteAndKeepsFile() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-deny-write");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, new WriteOnceModel(), parsed("改 hello.txt", null, "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(outcome.stdout().contains("--mode edit") || outcome.stdout().contains("未授权")
        || outcome.stdout().contains("不能"), outcome.stdout());
  }

  @Test
  void editModeVerifiesAfterWriteAndKeepsExitZeroOnFailure() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-verify");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");
    Path mvnw = cwd.resolve("mvnw");
    Files.writeString(mvnw, """
        #!/bin/sh
        echo 'Tests run: 1, Failures: 1'
        echo 'FAILURE expected'
        exit 1
        """);
    Files.setPosixFilePermissions(mvnw, java.util.EnumSet.of(
        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));

    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, new WriteOnceModel(), parsed("改 hello.txt", "edit", "json"), 8);
    JsonNode json = MAPPER.readTree(outcome.stdout());

    assertEquals(0, outcome.exitCode());
    assertTrue(outcome.stderr().contains("验证失败"), outcome.stderr());
    assertTrue(json.path("tests").isArray());
    assertEquals(1, json.path("tests").size(), outcome.stdout());
    assertFalse(json.path("tests").get(0).path("passed").asBoolean());
  }

  @Test
  void editModeWritesFileAndReportsSkippedDiff() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-edit");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, new WriteOnceModel(), parsed("改 hello.txt", "edit", "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertEquals("after", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(outcome.stdout().contains("无头编辑已跳过 Diff 确认"), outcome.stdout());
  }

  @Test
  void headlessEditStillRejectsFileChangedDuringReview() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-stale");
    Path file = cwd.resolve("hello.txt");
    Files.writeString(file, "before");
    TurnReport report = new TurnReport();
    var result = com.agentcode.tools.DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"),
        new com.agentcode.tool.ToolContext(cwd, allowingPermissions(cwd))
            .withFileReviewPrompt(request -> {
              try {
                Files.writeString(file, "changed during review");
              } catch (Exception error) {
                throw new IllegalStateException(error);
              }
              return new AcceptingHeadlessFileReviewPrompt(report).review(request);
            }));

    assertFalse(result.ok(), result.output());
    assertEquals("changed during review", Files.readString(file));
  }

  private static com.agentcode.permissions.PermissionManager allowingPermissions(Path root) throws Exception {
    return new com.agentcode.permissions.PermissionManager(
        root,
        new com.agentcode.permissions.PermissionStore(Files.createTempFile("permissions-headless-stale", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE);
  }

  @Test
  void askUserDoesNotHangAndTurnContinues() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-ask");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, new AskThenAnswerModel(), parsed("先提问", null, "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertTrue(outcome.stdout().contains("已经根据已有信息作答"), outcome.stdout());
  }

  @Test
  void jsonOutputContainsRequiredFields() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-json");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("问答", null, "json"), 8);
    JsonNode json = MAPPER.readTree(outcome.stdout());

    assertEquals(0, outcome.exitCode());
    assertTrue(json.has("result"));
    assertTrue(json.has("sessionId"));
    assertFalse(json.path("isError").asBoolean());
    assertTrue(json.has("deniedActions"));
    assertTrue(json.has("tests"));
    assertTrue(json.has("skippedDiffReview"));
    assertTrue(json.path("metrics").path("modelCalls").asInt() >= 1, json.toString());
  }

  @Test
  void invalidIgnoreFileStillRunsThenExitsOne() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-ignore");
    Files.writeString(cwd.resolve(".agentcodeignore"), "ok-rule\n[\n");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("问答", null, "text"), 8);

    assertEquals(1, outcome.exitCode());
    assertTrue(outcome.stderr().contains("忽略文件无法解析"), outcome.stderr());
    assertTrue(outcome.stdout().contains("Mock response"), outcome.stdout());
  }

  @Test
  void mockExplorePrintsStartAndSummary() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-explore");
    Files.writeString(cwd.resolve("found.txt"), "explore-target\n");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("请先只读探索仓库", null, "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertTrue(outcome.stderr().contains("只读探索已开始"), outcome.stderr());
    assertTrue(outcome.stdout().contains("摘要") || outcome.stderr().contains("摘要"),
        outcome.stdout() + outcome.stderr());
  }

  @Test
  void corruptHooksFileExitsOne() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-hooks");
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), "{");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("问答", null, "text"), 8);

    assertEquals(1, outcome.exitCode());
    assertTrue(outcome.stdout().contains("hooks.json") || outcome.stderr().contains("hooks.json"),
        outcome.stdout() + outcome.stderr());
  }

  @Test
  void mentioningHooksJsonInAnswerDoesNotForceExitOne() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-hooks-mention");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, new MentionHooksModel(), parsed("hooks.json 是什么", null, "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertTrue(outcome.stdout().contains("hooks.json"), outcome.stdout());
  }

  @Test
  void preToolUseDenyReasonGoesToStderr() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-hook-deny");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    Path script = hooksDir.resolve("deny_write.sh");
    Files.writeString(script, """
        #!/bin/sh
        echo denied-by-pre-hook
        exit 2
        """);
    Files.setPosixFilePermissions(script, java.util.EnumSet.of(
        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "match": "write_file", "command": ".agentcode/hooks/deny_write.sh" }
            ]
          }
        }
        """);

    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, new WriteOnceModel(), parsed("改 hello.txt", "edit", "text"), 8);

    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(outcome.stderr().contains("denied-by-pre-hook"), outcome.stderr());
  }

  @Test
  void cancelLeavesInterruptedAndExitsOne() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-cancel");
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicReference<HeadlessRunner.Outcome> outcome = new AtomicReference<>();
    Thread worker = new Thread(() -> {
      try {
        outcome.set(HeadlessRunner.run(cwd, new BlockingModel(started, release), parsed("慢任务", null, "text"), 8));
      } catch (Exception error) {
        throw new IllegalStateException(error);
      }
    });
    worker.start();
    assertTrue(started.await(5, TimeUnit.SECONDS));
    HeadlessRunner.cancelCurrent();
    release.countDown();
    worker.join(5_000);

    assertEquals(1, outcome.get().exitCode());
    assertTrue(outcome.get().stdout().contains("(Interrupted)")
        || outcome.get().stderr().contains("(Interrupted)"), outcome.get().stdout());
  }

  @Test
  void resumeContinuesSavedSession() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-resume");
    HeadlessRunner.Outcome first = HeadlessRunner.run(cwd, true, parsed("第一问", null, "text"), 8);
    HeadlessRunner.Outcome second = HeadlessRunner.run(
        cwd, com.agentcode.config.ConfigLoader.CliOverrides.NONE, true,
        parsed("第二问", null, "text"), 8, first.sessionId(), null);

    assertEquals(0, first.exitCode());
    assertEquals(0, second.exitCode());
    assertEquals(first.sessionId(), second.sessionId());
  }

  @Test
  void emptyModelResponseExitsOne() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-empty-model");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, new EmptyThenEmptyModel(), parsed("问答", null, "json"), 8);
    var json = MAPPER.readTree(outcome.stdout());

    assertEquals(1, outcome.exitCode());
    assertTrue(json.path("isError").asBoolean(), outcome.stdout());
    assertTrue(outcome.stdout().contains("empty response") || outcome.stdout().contains("空"),
        outcome.stdout());
  }

  @Test
  void legacyNameNoticeIsNotPrinted() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-legacy-notice");
    Files.createDirectories(cwd.resolve(".codeauto"));
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("问答", null, "text"), 8);

    assertEquals(0, outcome.exitCode(), outcome.stderr());
    assertFalse(outcome.stdout().contains("检测到已停用的旧名字"), outcome.stdout());
    assertFalse(outcome.stderr().contains("检测到已停用的旧名字"), outcome.stderr());
    assertFalse(outcome.stderr().contains("请自行改名"), outcome.stderr());
  }

  @Test
  void modelFailureWritesReasonAndNextStep() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-model-fail");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, new FailingModel(), parsed("问答", null, "text"), 8);

    assertEquals(1, outcome.exitCode());
    assertTrue(outcome.stderr().contains("HTTP 401"), outcome.stderr());
    assertTrue(outcome.stderr().contains("密钥"), outcome.stderr());
  }

  @Test
  void maxStepsStillExitsRuntime() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-max-steps");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, new AlwaysToolModel(), parsed("一直调用工具", "edit", "text"), 1);

    assertEquals(1, outcome.exitCode());
    assertTrue(outcome.stdout().contains("步数上限") || outcome.stderr().contains("步数上限")
        || outcome.stdout().contains("Reached maximum tool step limit"),
        outcome.stdout() + outcome.stderr());
  }

  @Test
  void missingResumeFailsClosed() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-missing-resume");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, com.agentcode.config.ConfigLoader.CliOverrides.NONE, true,
        parsed("问答", null, "text"), 8, "missing-session", null);

    assertEquals(1, outcome.exitCode());
    assertTrue(outcome.stderr().contains("missing-session"), outcome.stderr());
    assertTrue(outcome.stderr().contains("~/.agentcode"), outcome.stderr());
  }

  @Test
  void missingForkFailsClosed() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-missing-fork");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, com.agentcode.config.ConfigLoader.CliOverrides.NONE, true,
        parsed("问答", null, "json"), 8, null, "missing-fork");
    var json = MAPPER.readTree(outcome.stdout());

    assertEquals(1, outcome.exitCode());
    assertTrue(json.path("isError").asBoolean());
    assertTrue(outcome.stderr().contains("missing-fork") || outcome.stderr().contains("会话"),
        outcome.stderr());
  }

  @Test
  void secretReadDenialIsRecordedInReport() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-secret");
    Files.writeString(cwd.resolve(".npmrc"), "registry=https://registry.example.test\n");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(
        cwd, new ReadSecretOnceModel(), parsed("读配置", null, "json"), 8);
    JsonNode json = MAPPER.readTree(outcome.stdout());

    assertEquals(0, outcome.exitCode());
    assertTrue(json.path("deniedActions").isArray());
    assertTrue(json.path("deniedActions").size() > 0, outcome.stdout());
    assertTrue(outcome.stdout().contains("敏感") || json.path("deniedActions").toString().contains("敏感")
        || json.path("deniedActions").toString().contains("读取"), outcome.stdout());
  }

  @Test
  void failedTestIsRecordedInJsonAndDoesNotChangeExitCode() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-test-fail");
    Path mvn = cwd.resolve("mvn");
    Files.writeString(mvn, """
        #!/bin/sh
        echo 'Tests run: 2, Failures: 1'
        echo 'FAILURE expected'
        exit 1
        """);
    Files.setPosixFilePermissions(mvn, java.util.EnumSet.of(
        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("run ./mvn test", null, "json"), 8);
    JsonNode json = MAPPER.readTree(outcome.stdout());

    assertEquals(0, outcome.exitCode());
    assertFalse(json.path("isError").asBoolean());
    assertTrue(json.path("tests").isArray());
    assertEquals(1, json.path("tests").size(), outcome.stdout());
    assertFalse(json.path("tests").get(0).path("passed").asBoolean());
    assertTrue(outcome.stderr().contains("测试失败"), outcome.stderr());
  }

  @Test
  void planModeKeepsPlanText() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-plan");
    HeadlessRunner.Outcome outcome = HeadlessRunner.run(cwd, true, parsed("计划", "plan", "text"), 8);

    assertEquals(0, outcome.exitCode());
    assertTrue(outcome.stdout().contains("改 README"), outcome.stdout());
  }

  private static HeadlessLaunch.Parsed parsed(String task, String mode, String format) {
    return HeadlessLaunch.parse(new HeadlessLaunch.Request(
        true, task, null, false, false, false, mode, format, true, ""));
  }

  private static final class ReadSecretOnceModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "read_file",
                MAPPER.createObjectNode().put("path", ".npmrc"))),
            "准备读配置",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("已经处理读取结果", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class MentionHooksModel implements ModelAdapter {
    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      return new AgentStep.AssistantStep("项目钩子写在 .agentcode/hooks.json。", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class WriteOnceModel implements ModelAdapter {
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
      ChatMessage.ToolResultMessage latest = messages.stream()
          .filter(ChatMessage.ToolResultMessage.class::isInstance)
          .map(ChatMessage.ToolResultMessage.class::cast)
          .reduce((first, second) -> second)
          .orElseThrow();
      return new AgentStep.AssistantStep("写文件结果：" + latest.content(), AgentStep.Kind.FINAL, null);
    }
  }

  private static final class BlockingModel implements ModelAdapter {
    private final CountDownLatch started;
    private final CountDownLatch release;

    private BlockingModel(CountDownLatch started, CountDownLatch release) {
      this.started = started;
      this.release = release;
    }

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      started.countDown();
      try {
        if (!release.await(5, TimeUnit.SECONDS)) {
          throw new IllegalStateException("cancel test timed out");
        }
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      return new AgentStep.AssistantStep("不该作为成功结果", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class EmptyThenEmptyModel implements ModelAdapter {
    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      return new AgentStep.AssistantStep("", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class AskThenAnswerModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "ask_user",
                MAPPER.createObjectNode().put("question", "要继续吗？"))),
            "先问一句",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("已经根据已有信息作答", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class FailingModel implements ModelAdapter {
    @Override
    public AgentStep next(List<ChatMessage> messages) {
      throw new IllegalStateException("模型请求失败：HTTP 401 unauthorized");
    }
  }

  private static final class AlwaysToolModel implements ModelAdapter {
    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      return new AgentStep.ToolCallsStep(
          List.of(new ToolCall(UUID.randomUUID().toString(), "list_files", MAPPER.createObjectNode())),
          "",
          AgentStep.ContentKind.PROGRESS,
          null);
    }
  }
}
