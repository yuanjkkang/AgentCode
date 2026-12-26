package com.agentcode.cli;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliTurnExecutorTest {
  @Test
  void cancelDuringTurnAppendsInterruptedAndAllowsTheNextTurn() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-cancel");
    CountDownLatch firstModelEntered = new CountDownLatch(1);
    CountDownLatch allowFirstModelReturn = new CountDownLatch(1);
    AtomicReference<Integer> calls = new AtomicReference<>(0);
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new AssertionError("streaming path should be used");
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) {
        int call = calls.updateAndGet(value -> value + 1);
        if (call == 1) {
          firstModelEntered.countDown();
          await(allowFirstModelReturn);
          return new AgentStep.AssistantStep("first answer", AgentStep.Kind.FINAL, null);
        }
        return new AgentStep.AssistantStep("second answer", AgentStep.Kind.FINAL, null);
      }
    };
    AgentLoop loop = new AgentLoop(
        model,
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)),
        8);
    CliTurnExecutor executor = new CliTurnExecutor(loop);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("test"));
    messages.add(new ChatMessage.UserMessage("first"));

    AtomicReference<List<ChatMessage>> firstResult = new AtomicReference<>();
    Thread turn = new Thread(() -> {
      try {
        firstResult.set(executor.runTurn(messages));
      } catch (Exception error) {
        throw new RuntimeException(error);
      }
    });
    turn.start();
    assertTrue(firstModelEntered.await(2, TimeUnit.SECONDS), "第一轮模型调用应已开始");
    executor.cancel();
    allowFirstModelReturn.countDown();
    turn.join(2_000);

    assertEquals("(Interrupted)", lastAssistantContent(firstResult.get()));

    List<ChatMessage> next = new ArrayList<>(firstResult.get());
    next.add(new ChatMessage.UserMessage("second"));
    List<ChatMessage> secondResult = executor.runTurn(next);
    assertEquals("second answer", lastAssistantContent(secondResult));
  }

  private static String lastAssistantContent(List<ChatMessage> messages) {
    return messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .map(ChatMessage.AssistantMessage::content)
        .reduce((first, second) -> second)
        .orElse("");
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(2, TimeUnit.SECONDS)) {
        throw new IllegalStateException("timed out waiting for test latch");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }
}
