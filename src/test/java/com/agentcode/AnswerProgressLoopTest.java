package com.agentcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.AcceptingFileReviewPrompt;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerProgressLoopTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void answerTurnRejectsWriteAndLeavesFileUnchanged() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-answer-write");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    ModeController mode = new ModeController();
    List<String> toolOutputs = new ArrayList<>();
    AgentLoop loop = loop(cwd, mode, writeThenDone("note.txt", "changed"), toolOutputs);

    loop.runTurn(messages("还有没有要优化的地方"));

    assertEquals("keep", Files.readString(cwd.resolve("note.txt")));
    assertTrue(toolOutputs.stream().anyMatch(text -> text.contains("本轮只要评估，未改文件")));
  }

  @Test
  void explicitModifyRequestStillWrites() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-work-write");
    ModeController mode = new ModeController();
    AgentLoop loop = loop(cwd, mode, writeThenDone("note.txt", "changed"), new ArrayList<>());

    loop.runTurn(messages("帮我改这个文件"));

    assertEquals("changed", Files.readString(cwd.resolve("note.txt")));
  }

  @Test
  void askModeConstraintNoLongerMentionsPathThenDiff() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mode-copy");
    ModeController mode = new ModeController();
    List<String> systems = new ArrayList<>();
    ModelAdapter model = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
      @Override public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        messages.stream()
            .filter(ChatMessage.SystemMessage.class::isInstance)
            .map(ChatMessage.SystemMessage.class::cast)
            .forEach(message -> systems.add(message.content()));
        return next(messages);
      }
    };
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        context(cwd, mode), 2);
    loop.runTurn(messages("hello"));

    assertTrue(systems.stream().anyMatch(text -> text.contains("本轮结束后集中审查 Diff")));
    assertFalse(systems.stream().anyMatch(text -> text.contains("改文件仍先问路径，再确认 Diff")));
  }

  @Test
  void consecutiveEmptyGrepsAreRejectedOnFourthCall() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-empty-grep");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n");
    AtomicInteger calls = new AtomicInteger();
    List<String> outputs = new ArrayList<>();
    ModelAdapter model = scripted(calls, outputs, List.of(
        grep("no-such-1"), grep("no-such-2"), grep("no-such-3"), grep("no-such-4")));
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 8,
        resultListener(outputs), 200_000);

    loop.runTurn(messages("please search"));

    assertTrue(outputs.stream().anyMatch(text -> text.startsWith("没有匹配")));
    assertTrue(outputs.stream().anyMatch(text -> text.contains("连续 3 次文本搜索没有匹配")));
  }

  @Test
  void grepHitResetsEmptyCounter() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-grep-reset");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n");
    AtomicInteger calls = new AtomicInteger();
    List<String> outputs = new ArrayList<>();
    ModelAdapter model = scripted(calls, outputs, List.of(
        grep("missing-a"), grep("class App"), grep("missing-b"), grep("missing-c"), grep("missing-d")));
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 8,
        resultListener(outputs), 200_000);

    loop.runTurn(messages("please search"));

    assertTrue(outputs.stream().anyMatch(text -> text.contains("App.java:1:")));
    assertFalse(outputs.stream().anyMatch(text -> text.contains("连续 3 次文本搜索没有匹配")));
  }

  @Test
  void emptyGlobDoesNotTriggerGrepSpinGuard() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-empty-glob");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n");
    AtomicInteger calls = new AtomicInteger();
    List<String> outputs = new ArrayList<>();
    ModelAdapter model = scripted(calls, outputs, List.of(
        glob("**/*Missing.java"), glob("**/*Gone.java"), glob("**/*None.java"), grep("missing")));
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 8,
        resultListener(outputs), 200_000);

    loop.runTurn(messages("please search"));

    assertTrue(outputs.stream().anyMatch(text -> text.startsWith("没有匹配")));
    assertFalse(outputs.stream().anyMatch(text -> text.contains("连续 3 次文本搜索没有匹配")));
  }

  @Test
  void planConfirmSwitchesAnswerTurnBackToWork() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-answer");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger calls = new AtomicInteger();
    ModelAdapter model = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
      @Override public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        int step = calls.getAndIncrement();
        if (step == 0) {
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("p1", "present_plan",
                  MAPPER.createObjectNode().put("planText", "改 note.txt"))),
              "", AgentStep.ContentKind.PROGRESS, null);
        }
        if (step == 1) {
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("w1", "write_file",
                  MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"))),
              "", AgentStep.ContentKind.PROGRESS, null);
        }
        return next(messages);
      }
    };
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(), context(cwd, mode), 6);
    loop.setPlanConfirmPrompt(request -> new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK));

    loop.runTurn(messages("还有没有要优化的地方"));

    assertEquals("changed", Files.readString(cwd.resolve("note.txt")));
  }

  @Test
  void listenerReceivesWaitingAndToolActivity() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-activity");
    List<String> phases = new ArrayList<>();
    ModelAdapter model = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
      @Override public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        if (phases.stream().noneMatch(item -> item.startsWith("running_tool"))) {
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("t1", "list_files", MAPPER.createObjectNode().put("path", "."))),
              "", AgentStep.ContentKind.PROGRESS, null);
        }
        return next(messages);
      }
    };
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 4,
        new AgentLoopListener() {
          @Override public void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {
            phases.add(phase + ":" + toolCalls);
          }
        }, 200_000);

    loop.runTurn(messages("please list files"));

    assertTrue(phases.stream().anyMatch(item -> item.startsWith("waiting_model")));
    assertTrue(phases.stream().anyMatch(item -> item.startsWith("running_tool:1")));
  }

  private static AgentLoop loop(Path cwd, ModeController mode, ModelAdapter model, List<String> outputs)
      throws Exception {
    return new AgentLoop(model, DefaultTools.create(), context(cwd, mode), 4,
        resultListener(outputs), 200_000);
  }

  private static ToolContext context(Path cwd, ModeController mode) throws Exception {
    return new ToolContext(cwd, new PermissionManager(cwd))
        .withModeController(mode)
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE);
  }

  private static List<ChatMessage> messages(String user) {
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage(user));
    return messages;
  }

  private static ModelAdapter writeThenDone(String path, String content) {
    AtomicInteger calls = new AtomicInteger();
    return new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
      @Override public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        if (calls.getAndIncrement() == 0) {
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("w1", "write_file",
                  MAPPER.createObjectNode().put("path", path).put("content", content))),
              "", AgentStep.ContentKind.PROGRESS, null);
        }
        return next(messages);
      }
    };
  }

  private static ModelAdapter scripted(AtomicInteger calls, List<String> outputs, List<ToolCall> tools) {
    return new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
      @Override public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        int index = calls.getAndIncrement();
        if (index < tools.size()) {
          return new AgentStep.ToolCallsStep(List.of(tools.get(index)), "",
              AgentStep.ContentKind.PROGRESS, null);
        }
        return next(messages);
      }
    };
  }

  private static ToolCall grep(String pattern) {
    return new ToolCall("g-" + pattern, "grep_files", MAPPER.createObjectNode().put("pattern", pattern));
  }

  private static ToolCall glob(String pattern) {
    return new ToolCall("b-" + pattern, "glob_files", MAPPER.createObjectNode().put("pattern", pattern));
  }

  private static AgentLoopListener resultListener(List<String> outputs) {
    return new AgentLoopListener() {
      @Override public void onToolResult(String toolName, String output, boolean isError) {
        outputs.add(output == null ? "" : output);
      }
    };
  }
}
