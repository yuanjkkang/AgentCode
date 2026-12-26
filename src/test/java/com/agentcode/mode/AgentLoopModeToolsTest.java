package com.agentcode.mode;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopModeToolsTest {
  @Test
  void twoSessionsInDifferentModesReceiveDifferentVisibleTools() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-mode");
    RecordingAdapter planModel = new RecordingAdapter();
    RecordingAdapter askModel = new RecordingAdapter();
    ModeController planMode = new ModeController();
    planMode.switchIdle(AgentMode.PLAN);
    ModeController askMode = new ModeController();

    runOnce(cwd, planModel, planMode);
    runOnce(cwd, askModel, askMode);

    assertFalse(planModel.toolNames.contains("write_file"));
    assertFalse(planModel.toolNames.contains("run_command"));
    assertTrue(planModel.toolNames.contains("read_file"));
    assertTrue(askModel.toolNames.contains("write_file"));
    assertTrue(askModel.toolNames.contains("run_command"));
    assertTrue(planModel.sawPlanPrompt);
    assertFalse(planModel.sessionKeptPlanPrompt);
  }

  private static void runOnce(Path cwd, RecordingAdapter model, ModeController mode) throws Exception {
    PermissionManager permissions = new PermissionManager(cwd);
    ToolContext context = new ToolContext(cwd, permissions).withModeController(mode);
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(), context, 2);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("hello"));
    List<ChatMessage> result = loop.runTurn(messages);
    model.sessionKeptPlanPrompt = result.stream()
        .filter(ChatMessage.SystemMessage.class::isInstance)
        .map(ChatMessage.SystemMessage.class::cast)
        .anyMatch(message -> message.content().contains("present_plan"));
  }

  private static final class RecordingAdapter implements ModelAdapter {
    Set<String> toolNames = Set.of();
    boolean sawPlanPrompt;
    boolean sessionKeptPlanPrompt;

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) {
      return next(messages);
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
        List<ToolDefinition> visibleTools) {
      toolNames = visibleTools == null ? Set.of() : visibleTools.stream()
          .map(ToolDefinition::name)
          .collect(Collectors.toSet());
      sawPlanPrompt = messages.stream()
          .filter(ChatMessage.SystemMessage.class::isInstance)
          .map(ChatMessage.SystemMessage.class::cast)
          .anyMatch(message -> message.content().contains("present_plan"));
      return next(messages);
    }
  }
}
