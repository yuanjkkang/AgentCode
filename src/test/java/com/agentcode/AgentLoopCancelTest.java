package com.agentcode;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.SessionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopCancelTest {
  @Test
  void cancelDuringModelCallKeepsTheReturnedAnswerAndAppendsInterrupted() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-cancel-final");
    CountDownLatch modelEntered = new CountDownLatch(1);
    CountDownLatch allowModelReturn = new CountDownLatch(1);
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new AssertionError("streaming path should be used");
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) {
        modelEntered.countDown();
        await(allowModelReturn);
        return new AgentStep.AssistantStep("partial answer", AgentStep.Kind.FINAL, null);
      }
    };
    AgentLoop loop = new AgentLoop(
        model,
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)),
        8,
        AgentLoopListener.NOOP,
        200_000);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("test"));
    messages.add(new ChatMessage.UserMessage("please answer"));

    AtomicReference<List<ChatMessage>> result = new AtomicReference<>();
    Thread turn = new Thread(() -> {
      try {
        result.set(loop.runTurn(messages));
      } catch (Exception error) {
        throw new RuntimeException(error);
      }
    });
    turn.start();
    assertTrue(modelEntered.await(2, TimeUnit.SECONDS), "模型调用应已开始");
    loop.cancel();
    allowModelReturn.countDown();
    turn.join(2_000);

    List<ChatMessage> finished = result.get();
    assertTrue(finished.stream().anyMatch(message ->
        message instanceof ChatMessage.AssistantMessage assistant
            && "partial answer".equals(assistant.content())));
    assertEquals("(Interrupted)", lastAssistantContent(finished));
  }

  @Test
  void cancelDuringModelCallDoesNotExecuteReturnedTools() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-cancel-tools");
    CountDownLatch modelEntered = new CountDownLatch(1);
    CountDownLatch allowModelReturn = new CountDownLatch(1);
    AtomicInteger toolStarts = new AtomicInteger();
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new AssertionError("streaming path should be used");
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) {
        modelEntered.countDown();
        await(allowModelReturn);
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall("toolu_cancel", "list_files", new ObjectMapper().createObjectNode())),
            "I will inspect the workspace.",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
    };
    AgentLoop loop = new AgentLoop(
        model,
        DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)),
        8,
        new AgentLoopListener() {
          @Override
          public void onToolStart(String toolName, com.fasterxml.jackson.databind.JsonNode input) {
            toolStarts.incrementAndGet();
          }
        },
        200_000);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("test"));
    messages.add(new ChatMessage.UserMessage("please list files"));

    AtomicReference<List<ChatMessage>> result = new AtomicReference<>();
    Thread turn = new Thread(() -> {
      try {
        result.set(loop.runTurn(messages));
      } catch (Exception error) {
        throw new RuntimeException(error);
      }
    });
    turn.start();
    assertTrue(modelEntered.await(2, TimeUnit.SECONDS), "模型调用应已开始");
    loop.cancel();
    allowModelReturn.countDown();
    turn.join(2_000);

    assertEquals(0, toolStarts.get(), "取消后不应再执行模型刚返回的工具");
    assertEquals("(Interrupted)", lastAssistantContent(result.get()));
    assertFalse(result.get().stream().anyMatch(ChatMessage.ToolResultMessage.class::isInstance));
  }

  @Test
  void cancelledTurnIsSavedWithInterrupted() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-cancel-save");
    Path home = Files.createTempDirectory("agentcode-loop-cancel-home");
    String previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", home.toString());
    try {
      CountDownLatch modelEntered = new CountDownLatch(1);
      CountDownLatch allowModelReturn = new CountDownLatch(1);
      ModelAdapter model = new ModelAdapter() {
        @Override
        public AgentStep next(List<ChatMessage> messages) {
          throw new AssertionError("streaming path should be used");
        }

        @Override
        public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) {
          modelEntered.countDown();
          await(allowModelReturn);
          return new AgentStep.AssistantStep("partial answer", AgentStep.Kind.FINAL, null);
        }
      };
      AgentLoop loop = new AgentLoop(
          model,
          DefaultTools.create(),
          new ToolContext(cwd, new PermissionManager(cwd)),
          8);
      List<ChatMessage> messages = new ArrayList<>();
      messages.add(new ChatMessage.SystemMessage("test"));
      messages.add(new ChatMessage.UserMessage("please answer"));

      AtomicReference<List<ChatMessage>> result = new AtomicReference<>();
      Thread turn = new Thread(() -> {
        try {
          result.set(loop.runTurn(messages));
        } catch (Exception error) {
          throw new RuntimeException(error);
        }
      });
      turn.start();
      assertTrue(modelEntered.await(2, TimeUnit.SECONDS), "模型调用应已开始");
      loop.cancel();
      allowModelReturn.countDown();
      turn.join(2_000);

      SessionStore store = new SessionStore(cwd);
      store.save("cancel01", result.get(), 0);
      List<ChatMessage> loaded = store.load("cancel01");
      assertTrue(loaded.stream().anyMatch(message ->
          message instanceof ChatMessage.AssistantMessage assistant
              && "(Interrupted)".equals(assistant.content())));
    } finally {
      if (previousHome == null) System.clearProperty("agentcode.home");
      else System.setProperty("agentcode.home", previousHome);
    }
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
