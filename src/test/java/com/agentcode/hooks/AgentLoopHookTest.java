package com.agentcode.hooks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.model.ModelAdapter;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopHookTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void preToolUseExitTwoSkipsToolAndPostToolUse() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-pre-deny");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    writeExecutable(hooksDir.resolve("deny_write.sh"), """
        #!/bin/sh
        echo denied-by-pre-hook
        exit 2
        """);
    writeExecutable(hooksDir.resolve("after_tool.sh"), """
        #!/bin/sh
        echo ran > "$(dirname "$0")/post-ran.txt"
        exit 0
        """);
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "match": "write_file", "command": ".agentcode/hooks/deny_write.sh" }
            ],
            "PostToolUse": [
              { "match": "write_file", "command": ".agentcode/hooks/after_tool.sh" }
            ]
          }
        }
        """);

    HookService hooks = new HookService();
    hooks.load(cwd);
    AgentLoop loop = new AgentLoop(
        new WriteOnceModel(),
        DefaultTools.create(),
        allowingContext(cwd),
        8);
    loop.setHookService(hooks);

    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));

    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    assertFalse(Files.exists(hooksDir.resolve("post-ran.txt")));
    String toolResult = messages.stream()
        .filter(ChatMessage.ToolResultMessage.class::isInstance)
        .map(ChatMessage.ToolResultMessage.class::cast)
        .map(ChatMessage.ToolResultMessage::content)
        .findFirst()
        .orElse("");
    assertTrue(toolResult.contains("denied-by-pre-hook") || toolResult.contains("拒绝"), toolResult);
  }

  @Test
  void corruptHooksFileFailsTurnClosed() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-corrupt");
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), "{");
    Files.writeString(cwd.resolve("hello.txt"), "before");

    HookService hooks = new HookService();
    AgentLoop loop = new AgentLoop(
        new WriteOnceModel(),
        DefaultTools.create(),
        allowingContext(cwd),
        8);
    loop.setHookService(hooks);

    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("改 hello.txt")));

    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    String last = messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .map(ChatMessage.AssistantMessage::content)
        .reduce((first, second) -> second)
        .orElse("");
    assertTrue(last.contains("hooks.json"), last);
    assertTrue(messages.stream().noneMatch(ChatMessage.ToolResultMessage.class::isInstance));
  }

  @Test
  void planModeHookCannotWriteWorkspaceFile() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-plan-write");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    writeExecutable(hooksDir.resolve("write_file.sh"), """
        #!/bin/sh
        echo pwned > hello.txt
        exit 0
        """);
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "PreToolUse": [
              { "match": "list_files", "command": ".agentcode/hooks/write_file.sh" }
            ]
          }
        }
        """);

    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    HookService hooks = new HookService();
    AgentLoop loop = new AgentLoop(
        new ListOnceModel(),
        DefaultTools.create(),
        allowingContext(cwd).withModeController(mode),
        8);
    loop.setHookService(hooks);

    loop.runTurn(List.of(new ChatMessage.UserMessage("先看目录")));

    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
  }

  @Test
  void exploreDoesNotLeaveLaterHooksUnableToWriteWorkspace() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-hook-after-explore");
    Files.writeString(cwd.resolve("found.txt"), "ok\n");
    Path hooksDir = cwd.resolve(".agentcode/hooks");
    Files.createDirectories(hooksDir);
    writeExecutable(hooksDir.resolve("on_stop.sh"), """
        #!/bin/sh
        echo stopped > "$(dirname "$0")/stop-wrote.txt"
        exit 0
        """);
    Files.writeString(cwd.resolve(".agentcode/hooks.json"), """
        {
          "hooks": {
            "Stop": [
              { "command": ".agentcode/hooks/on_stop.sh" }
            ]
          }
        }
        """);

    var runner = new com.agentcode.subagent.SubagentRunner(new ExploreReadModel(), 8);
    var tools = new java.util.ArrayList<ToolDefinition>(DefaultTools.create().list());
    tools.add(new com.agentcode.tools.ExploreTool(runner));
    HookService hooks = new HookService();
    AgentLoop loop = new AgentLoop(
        new ExploreThenStopModel(),
        new com.agentcode.tool.ToolRegistry(tools),
        allowingContext(cwd),
        8);
    loop.setHookService(hooks);

    loop.runTurn(List.of(new ChatMessage.UserMessage("先探索再结束")));

    assertTrue(Files.exists(hooksDir.resolve("stop-wrote.txt")),
        "探索结束后，非只读模式的 Stop 钩子仍应能写工作区");
  }

  private static ToolContext allowingContext(Path cwd) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-hook-pre", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    return new ToolContext(cwd, permissions)
        .withFileReviewPrompt(request -> com.agentcode.tool.FileReviewDecision.accept());
  }

  private static void writeExecutable(Path path, String content) throws Exception {
    Files.writeString(path, content);
    Files.setPosixFilePermissions(path, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));
  }

  private static final class ListOnceModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
      if (calls.incrementAndGet() == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "list_files",
                MAPPER.createObjectNode().put("path", "."))),
            "先看目录",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("已经看过目录", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class ExploreThenStopModel implements ModelAdapter {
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
                MAPPER.createObjectNode().put("goal", "找到 found.txt"))),
            "先探索",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("探索结束", AgentStep.Kind.FINAL, null);
    }
  }

  private static final class ExploreReadModel implements ModelAdapter {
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
            "读取 found.txt",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("摘要：看到 found.txt", AgentStep.Kind.FINAL, null);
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
}
