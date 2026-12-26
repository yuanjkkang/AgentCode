package com.agentcode.evaluation;

import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopStrategyTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void twoFailedToolsPutCheckRequirementIntoTheNextTurnPrompt() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-strategy");
    SessionStrategyState strategy = SessionStrategyState.inMemory("loop1");
    AtomicInteger calls = new AtomicInteger();
    List<String> prompts = new ArrayList<>();
    ModelAdapter model = messages -> {
      ChatMessage first = messages.getFirst();
      prompts.add(first instanceof ChatMessage.SystemMessage system ? system.content() : "");
      int call = calls.getAndIncrement();
      if (call < 2) {
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall("toolu_missing_" + call, "read_file",
                MAPPER.createObjectNode().put("path", "missing-" + call + ".txt"))),
            "",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
    };

    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 8);
    loop.setPromptAssembler(new SystemPromptAssembler(new RepoMapService()));
    loop.setSessionStrategyState(strategy);

    List<ChatMessage> firstTurn = new ArrayList<>();
    firstTurn.add(new ChatMessage.SystemMessage("stale"));
    firstTurn.add(new ChatMessage.UserMessage("read missing files"));
    loop.runTurn(firstTurn);

    assertTrue(strategy.noticeForIdle().display().contains("连续工具失败"));
    assertFalse(prompts.getFirst().contains("Next-turn strategy"), prompts.getFirst());

    List<ChatMessage> secondTurn = new ArrayList<>();
    secondTurn.add(new ChatMessage.SystemMessage("stale"));
    secondTurn.add(new ChatMessage.UserMessage("continue"));
    loop.runTurn(secondTurn);

    String nextPrompt = prompts.getLast();
    assertTrue(nextPrompt.contains("## Next-turn strategy"), nextPrompt);
    assertTrue(nextPrompt.contains("先核对相关文件和最近命令输出"), nextPrompt);
  }
}
