package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.model.ModelAdapter;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiStrategyTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-tui-strategy-home").toString());
  }

  @AfterEach
  void restoreHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void twoFailedToolsShowIdleAndTurnNotices() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-strategy");
    AtomicInteger calls = new AtomicInteger();
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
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
    };
    TuiApp app = new TuiApp(DefaultTools.create(), model, cwd, 8, RuntimeConfig.DEFAULTS,
        new GitCheckpointService(), new SystemPromptAssembler(new RepoMapService()), new RepoMapService());
    app.prepareHeadless();
    app.submitText("读缺失文件");
    waitUntilIdle(app);

    assertTrue(app.strategyIdleNotice().contains("连续工具失败"), app.strategyIdleNotice());
    app.submitText("继续");
    waitUntilIdle(app);
    String transcript = app.transcriptSnapshot().toString();
    assertTrue(transcript.contains("连续工具失败"), transcript);
    String prompt = app.messages().getFirst() instanceof ChatMessage.SystemMessage system
        ? system.content() : "";
    assertTrue(prompt.contains("Next-turn strategy") || app.systemPrompt().contains("Next-turn strategy"),
        prompt + "\n" + app.systemPrompt());
  }

  private static void waitUntilIdle(TuiApp app) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (!app.isBusy()) return;
      Thread.sleep(20);
    }
    throw new AssertionError("TUI 本轮在超时前没有结束");
  }
}
