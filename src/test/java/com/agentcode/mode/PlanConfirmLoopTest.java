package com.agentcode.mode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanConfirmLoopTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void confirmingPlanContinuesTurnAndSwitchesToAsk() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-confirm");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger confirms = new AtomicInteger();
    ScriptedModel model = new ScriptedModel();
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode), 4);
    loop.setPlanConfirmPrompt(request -> {
      confirms.incrementAndGet();
      assertTrue(request.planText().contains("改 README"));
      return new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK);
    });

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    loop.runTurn(messages);

    assertEquals(1, confirms.get());
    assertEquals(AgentMode.ASK, mode.current());
    assertEquals(2, model.calls.get());
    assertTrue(model.secondCallSawWriteTool);
  }

  @Test
  void ordinaryFinalReplyInPlanDoesNotOpenConfirm() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-final");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger confirms = new AtomicInteger();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          @Override
          public AgentStep next(List<ChatMessage> messages) {
            return new AgentStep.AssistantStep("这只是问答", AgentStep.Kind.FINAL, null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4);
    loop.setPlanConfirmPrompt(request -> {
      confirms.incrementAndGet();
      return new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK);
    });

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("这个项目是做什么的"));
    loop.runTurn(messages);

    assertEquals(0, confirms.get());
    assertEquals(AgentMode.PLAN, mode.current());
  }

  @Test
  void toolsAfterPresentPlanInSameBatchAreSkipped() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-skip");
    Path target = cwd.resolve("should-not-exist.txt");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    List<String> started = new ArrayList<>();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          int calls;

          @Override
          public AgentStep next(List<ChatMessage> messages) {
            calls++;
            if (calls == 1) {
              return new AgentStep.ToolCallsStep(
                  List.of(
                      new ToolCall("plan-1", "present_plan",
                          MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期")),
                      new ToolCall("write-1", "write_file",
                          MAPPER.createObjectNode().put("path", "should-not-exist.txt").put("content", "no"))),
                  "提交计划",
                  AgentStep.ContentKind.PROGRESS,
                  null);
            }
            return new AgentStep.AssistantStep("已跳过同批写入", AgentStep.Kind.FINAL, null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4,
        new AgentLoopListener() {
          @Override
          public void onToolStart(String toolName, com.fasterxml.jackson.databind.JsonNode input) {
            started.add(toolName);
          }
        },
        200_000);
    loop.setPlanConfirmPrompt(request -> new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK));

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    loop.runTurn(messages);

    assertEquals(List.of("present_plan"), started);
    assertTrue(Files.notExists(target));
  }

  @Test
  void confirmExecuteInjectsAskPromptOnlyIntoNextModelRequest() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-prompt");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    List<String> secondRequestSystems = new ArrayList<>();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          int calls;

          @Override
          public AgentStep next(List<ChatMessage> messages) {
            calls++;
            if (calls == 1) {
              return new AgentStep.ToolCallsStep(
                  List.of(new ToolCall("plan-1", "present_plan",
                      MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
                  "这是计划",
                  AgentStep.ContentKind.PROGRESS,
                  null);
            }
            for (ChatMessage message : messages) {
              if (message instanceof ChatMessage.SystemMessage system) {
                secondRequestSystems.add(system.content());
              }
            }
            return new AgentStep.AssistantStep("开始执行", AgentStep.Kind.FINAL, null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4);
    loop.setPlanConfirmPrompt(request -> new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK));

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    List<ChatMessage> finished = loop.runTurn(messages);

    assertTrue(secondRequestSystems.stream().anyMatch(text -> text.contains("改前询问")));
    assertTrue(secondRequestSystems.stream().noneMatch(text -> text.contains("计划模式")));
    assertTrue(finished.stream().noneMatch(message ->
        message instanceof ChatMessage.SystemMessage system
            && (system.content().contains("改前询问") || system.content().contains("计划模式"))));
  }

  @Test
  void cancelDuringPlanConfirmStaysInPlanAndAppendsInterrupted() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-cancel");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AgentLoop[] loopRef = new AgentLoop[1];
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          @Override
          public AgentStep next(List<ChatMessage> messages) {
            return new AgentStep.ToolCallsStep(
                List.of(new ToolCall("plan-1", "present_plan",
                    MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
                "这是计划",
                AgentStep.ContentKind.PROGRESS,
                null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4);
    loopRef[0] = loop;
    loop.setPlanConfirmPrompt(request -> {
      loopRef[0].cancel();
      return new PlanConfirmDecision(PlanConfirmChoice.STOP);
    });

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    List<ChatMessage> finished = loop.runTurn(messages);

    assertEquals(AgentMode.PLAN, mode.current());
    assertTrue(finished.stream().anyMatch(message ->
        message instanceof ChatMessage.AssistantMessage assistant
            && "(Interrupted)".equals(assistant.content())));
  }

  @Test
  void confirmExecuteResetsRemainingSteps() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-steps");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger calls = new AtomicInteger();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          @Override
          public AgentStep next(List<ChatMessage> messages) {
            int call = calls.incrementAndGet();
            if (call == 1) {
              return new AgentStep.ToolCallsStep(
                  List.of(new ToolCall("plan-1", "present_plan",
                      MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
                  "这是计划",
                  AgentStep.ContentKind.PROGRESS,
                  null);
            }
            return new AgentStep.AssistantStep("开始执行", AgentStep.Kind.FINAL, null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        1);
    loop.setPlanConfirmPrompt(request -> new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK));

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    loop.runTurn(messages);

    assertEquals(2, calls.get());
    assertEquals(AgentMode.ASK, mode.current());
  }

  @Test
  void reviseEndsTurnAndStaysInPlan() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-revise");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger calls = new AtomicInteger();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          @Override
          public AgentStep next(List<ChatMessage> messages) {
            calls.incrementAndGet();
            return new AgentStep.ToolCallsStep(
                List.of(new ToolCall("plan-1", "present_plan",
                    MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
                "这是计划",
                AgentStep.ContentKind.PROGRESS,
                null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4);
    loop.setPlanConfirmPrompt(request -> new PlanConfirmDecision(PlanConfirmChoice.REVISE));

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    loop.runTurn(messages);

    assertEquals(1, calls.get());
    assertEquals(AgentMode.PLAN, mode.current());
  }

  @Test
  void defaultConfirmPromptStaysInPlanAfterPresentPlan() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-default");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger calls = new AtomicInteger();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          @Override
          public AgentStep next(List<ChatMessage> messages) {
            calls.incrementAndGet();
            return new AgentStep.ToolCallsStep(
                List.of(new ToolCall("plan-1", "present_plan",
                    MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
                "这是计划",
                AgentStep.ContentKind.PROGRESS,
                null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4);

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("先给计划"));
    loop.runTurn(messages);

    assertEquals(1, calls.get());
    assertEquals(AgentMode.PLAN, mode.current());
  }

  @Test
  void chatApprovalCannotLeavePlan() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-plan-chat");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    AtomicInteger confirms = new AtomicInteger();
    AgentLoop loop = new AgentLoop(
        new ModelAdapter() {
          @Override
          public AgentStep next(List<ChatMessage> messages) {
            return new AgentStep.AssistantStep("好的，我开始改", AgentStep.Kind.FINAL, null);
          }
        },
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode),
        4);
    loop.setPlanConfirmPrompt(request -> {
      confirms.incrementAndGet();
      return new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK);
    });

    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("好的"));
    loop.runTurn(messages);

    assertEquals(0, confirms.get());
    assertEquals(AgentMode.PLAN, mode.current());
  }

  private static final class ScriptedModel implements ModelAdapter {
    final AtomicInteger calls = new AtomicInteger();
    boolean secondCallSawWriteTool;

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
        List<ToolDefinition> visibleTools) {
      int call = calls.incrementAndGet();
      if (call == 1) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall(UUID.randomUUID().toString(), "present_plan",
                MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
            "这是计划",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      secondCallSawWriteTool = visibleTools.stream().anyMatch(tool -> "write_file".equals(tool.name()));
      return new AgentStep.AssistantStep("开始执行", AgentStep.Kind.FINAL, null);
    }
  }
}
