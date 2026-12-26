package com.agentcode.cli;

import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.model.ModelAdapter;
import com.agentcode.tool.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeadlessStrategyTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-headless-strategy-home").toString());
  }

  @AfterEach
  void restoreHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void firstPrintDoesNotShowStrategyButResumeDoes() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-headless-strategy");
    HeadlessRunner.Outcome first = HeadlessRunner.run(cwd, new FailTwiceThenDoneModel(), parsed("读缺失文件"), 8);

    assertEquals(0, first.exitCode());
    assertFalse(first.stderr().contains("连续工具失败"), first.stderr());

    HeadlessRunner.Outcome second = HeadlessRunner.run(
        cwd, com.agentcode.config.ConfigLoader.CliOverrides.NONE, true,
        parsed("继续"), 8, first.sessionId(), null);

    assertEquals(0, second.exitCode());
    assertTrue(second.stderr().contains("连续工具失败"), second.stderr());
  }

  private static HeadlessLaunch.Parsed parsed(String task) {
    return HeadlessLaunch.parse(new HeadlessLaunch.Request(
        true, task, null, false, false, false, null, "text", true, ""));
  }

  private static final class FailTwiceThenDoneModel implements ModelAdapter {
    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      return next(messages, AgentLoopListener.NOOP, List.of());
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> visibleTools) {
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
    }
  }
}
