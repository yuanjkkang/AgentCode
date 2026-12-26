package com.agentcode.subagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.ExploreTool;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExploreToolTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String FULLTEXT = "UNIQUE_SUBAGENT_FULLTEXT_LINE";

  @Test
  void exploreReturnsSummaryAndPathsWithoutLeakingSearchDump() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-summary");
    Files.writeString(cwd.resolve("found.txt"), FULLTEXT + "\n");

    SubagentRunner runner = new SubagentRunner(new ExploreOnceModel(), 8);
    ToolRegistry tools = toolsWithExplore(runner);
    AgentLoop loop = new AgentLoop(new MainExploreModel(), tools, allowingContext(cwd), 8);

    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("先只读探索目标")));

    String exploreResult = messages.stream()
        .filter(ChatMessage.ToolResultMessage.class::isInstance)
        .map(ChatMessage.ToolResultMessage.class::cast)
        .filter(result -> "explore".equals(result.toolName()))
        .map(ChatMessage.ToolResultMessage::content)
        .findFirst()
        .orElse("");
    assertTrue(exploreResult.contains("found.txt"), exploreResult);
    assertTrue(exploreResult.contains("摘要") || exploreResult.contains("结论"), exploreResult);
    String joined = messages.stream()
        .map(ExploreToolTest::messageText)
        .reduce("", (left, right) -> left + "\n" + right);
    assertFalse(joined.contains(FULLTEXT), joined);
  }

  @Test
  void subagentCannotWriteAskRunCommandExploreOrMcp() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-deny");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    SubagentRunner runner = new SubagentRunner(new ForbiddenToolsModel(), 8);
    String output = runner.run("尝试越权", "", allowingContext(cwd), null);

    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(output.contains("摘要") || output.contains("探索"), output);
    assertFalse(output.contains("hello-written"), output);
  }

  @Test
  void exploreCannotReadEnvSecrets() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-env");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=should-not-leak\n");
    SubagentRunner runner = new SubagentRunner(new ReadEnvModel(), 8);
    String output = runner.run("读取配置", "", allowingContext(cwd), null);

    assertFalse(output.contains("should-not-leak"), output);
    assertFalse(output.contains("SECRET_TOKEN=should-not-leak"), output);
  }

  @Test
  void subagentReadStillHonorsPreToolUseDeny() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-hook");
    Files.writeString(cwd.resolve("found.txt"), FULLTEXT + "\n");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    Path script = hooksDir.resolve("deny_read.sh");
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
              { "match": "read_file", "command": ".agentcode/hooks/deny_read.sh" }
            ]
          }
        }
        """);

    com.agentcode.hooks.HookService hooks = new com.agentcode.hooks.HookService();
    SubagentRunner runner = new SubagentRunner(new ReadFoundModel(), 8);
    String output = runner.run("读取 found.txt", "", allowingContext(cwd), hooks);

    assertTrue(output.contains("denied-by-pre-hook") || output.contains("拒绝")
        || output.contains("失败"), output);
    assertFalse(output.contains(FULLTEXT), output);
  }

  @Test
  void exploreUsesMainLoopMaxStepsWithoutRelyingOnSharedRunnerField() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-steps");
    Files.writeString(cwd.resolve("found.txt"), "ok\n");
    LoopingSubModel sub = new LoopingSubModel();
    SubagentRunner runner = new SubagentRunner(sub, 20);
    AgentLoop loop = new AgentLoop(new MainExploreModel(), toolsWithExplore(runner), allowingContext(cwd), 2);

    loop.runTurn(List.of(new ChatMessage.UserMessage("先只读探索目标")));

    assertTrue(sub.calls() <= 2, "探索步数应跟随主循环，实际调用 " + sub.calls());
    runner.setMaxSteps(20);
    LoopingSubModel other = new LoopingSubModel();
    SubagentRunner isolated = new SubagentRunner(other, 20);
    AgentLoop otherLoop = new AgentLoop(new MainExploreModel(), toolsWithExplore(isolated), allowingContext(cwd), 3);
    otherLoop.runTurn(List.of(new ChatMessage.UserMessage("先只读探索目标")));
    assertTrue(other.calls() <= 3, "另一轮探索步数应独立，实际调用 " + other.calls());
  }

  @Test
  void exploreUsesReboundModelAfterSwitch() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-rebind");
    Files.writeString(cwd.resolve("found.txt"), FULLTEXT + "\n");
    CountingExploreModel first = new CountingExploreModel("第一模型");
    CountingExploreModel second = new CountingExploreModel("第二模型");
    SubagentRunner runner = new SubagentRunner(first, 8);
    ToolRegistry tools = toolsWithExplore(runner);

    new ExploreTool(runner).run(MAPPER.createObjectNode().put("goal", "找到目标文件"), allowingContext(cwd));
    int firstCalls = first.calls();
    assertTrue(firstCalls > 0, "切换前应使用原模型");

    ExploreTool.bindModel(tools, second);
    new ExploreTool(runner).run(MAPPER.createObjectNode().put("goal", "找到目标文件"), allowingContext(cwd));

    assertTrue(second.calls() > 0, "切换模型后探索必须走新模型");
    assertEquals(firstCalls, first.calls(), "切换后不得继续调用旧模型");
  }

  @Test
  void subagentDoesNotRunStopHook() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-explore-stop");
    Files.writeString(cwd.resolve("found.txt"), "ok\n");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    Path script = hooksDir.resolve("on_stop.sh");
    Files.writeString(script, """
        #!/bin/sh
        echo stopped > "$(dirname "$0")/stop-ran.txt"
        exit 0
        """);
    Files.setPosixFilePermissions(script, java.util.EnumSet.of(
        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "Stop": [
              { "command": ".agentcode/hooks/on_stop.sh" }
            ]
          }
        }
        """);

    com.agentcode.hooks.HookService hooks = new com.agentcode.hooks.HookService();
    SubagentRunner runner = new SubagentRunner(new ReadFoundModel(), 8);
    runner.run("读取 found.txt", "", allowingContext(cwd), hooks);

    assertEquals(0, hooks.stopInvocations(), "子循环结束不得运行 Stop");
    assertFalse(Files.exists(hooksDir.resolve("stop-ran.txt")));
  }

  private static String messageText(ChatMessage message) {
    if (message instanceof ChatMessage.ToolResultMessage tool) return tool.content();
    if (message instanceof ChatMessage.AssistantMessage assistant) return assistant.content();
    if (message instanceof ChatMessage.UserMessage user) return user.content();
    if (message instanceof ChatMessage.AssistantProgressMessage progress) return progress.content();
    return "";
  }

  private static ToolRegistry toolsWithExplore(SubagentRunner runner) {
    List<ToolDefinition> tools = new ArrayList<>(DefaultTools.create().list());
    tools.add(new ExploreTool(runner));
    return new ToolRegistry(tools);
  }

  private static ToolContext allowingContext(Path cwd) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-explore", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    return new ToolContext(cwd, permissions);
  }

  private static final class MainExploreModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "explore",
                MAPPER.createObjectNode().put("goal", "找到目标文件").put("scope", "整个仓库"))),
            "先做只读探索",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("已经根据探索摘要继续", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class ForbiddenToolsModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      int n = calls.incrementAndGet();
      if (n == 1) {
        return tool("write_file", MAPPER.createObjectNode().put("path", "hello.txt").put("content", "hello-written"));
      }
      if (n == 2) {
        return tool("ask_user", MAPPER.createObjectNode().put("question", "继续吗？"));
      }
      if (n == 3) {
        return tool("run_command", MAPPER.createObjectNode().put("command", "echo hi"));
      }
      if (n == 4) {
        return tool("explore", MAPPER.createObjectNode().put("goal", "再探一层"));
      }
      if (n == 5) {
        return tool("mcp_demo_search", MAPPER.createObjectNode());
      }
      String last = messages.stream()
          .filter(ChatMessage.ToolResultMessage.class::isInstance)
          .map(ChatMessage.ToolResultMessage.class::cast)
          .map(ChatMessage.ToolResultMessage::content)
          .reduce((first, second) -> second)
          .orElse("");
      return new AgentStep.AssistantStep("越权结果：" + last, AgentStep.Kind.FINAL, null);
    }

    private static AgentStep tool(String name, com.fasterxml.jackson.databind.node.ObjectNode input) {
      return new AgentStep.ToolCallsStep(
          List.of(new ToolCall(UUID.randomUUID().toString(), name, input)),
          "尝试 " + name,
          AgentStep.ContentKind.PROGRESS,
          null);
    }
  }

  private static final class ReadFoundModel implements ModelAdapter {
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
                MAPPER.createObjectNode().put("path", "found.txt"))),
            "读文件",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      ChatMessage.ToolResultMessage latest = messages.stream()
          .filter(ChatMessage.ToolResultMessage.class::isInstance)
          .map(ChatMessage.ToolResultMessage.class::cast)
          .reduce((first, second) -> second)
          .orElseThrow();
      return new AgentStep.AssistantStep("读取结果：" + latest.content(), AgentStep.Kind.FINAL, null);
    }
  }

  private static final class ReadEnvModel implements ModelAdapter {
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
                MAPPER.createObjectNode().put("path", ".env"))),
            "读配置",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      ChatMessage.ToolResultMessage latest = messages.stream()
          .filter(ChatMessage.ToolResultMessage.class::isInstance)
          .map(ChatMessage.ToolResultMessage.class::cast)
          .reduce((first, second) -> second)
          .orElseThrow();
      return new AgentStep.AssistantStep("读取结果：" + latest.content(), AgentStep.Kind.FINAL, null);
    }
  }

  private static final class CountingExploreModel implements ModelAdapter {
    private final String label;
    private final AtomicInteger calls = new AtomicInteger();

    CountingExploreModel(String label) {
      this.label = label;
    }

    int calls() {
      return calls.get();
    }

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "grep_files",
                MAPPER.createObjectNode().put("pattern", FULLTEXT))),
            label + " 搜索目标",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep(label + " 结论：目标在 found.txt", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class LoopingSubModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    int calls() {
      return calls.get();
    }

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      calls.incrementAndGet();
      return new AgentStep.ToolCallsStep(
          List.of(new ToolCall(UUID.randomUUID().toString(), "list_files",
              MAPPER.createObjectNode().put("path", "."))),
          "继续列出文件",
          AgentStep.ContentKind.PROGRESS,
          null);
    }
  }

  private static final class ExploreOnceModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "grep_files",
                MAPPER.createObjectNode().put("pattern", FULLTEXT))),
            "搜索目标",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("结论：目标在 found.txt", AgentStep.Kind.FINAL, null);
    }
  }
}
