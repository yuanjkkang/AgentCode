package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.ModelAdapter;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiTurnFailureTest {
  private String previousHome;

  @BeforeEach
  void isolateHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-tui-fail-home").toString());
  }

  @AfterEach
  void restoreHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void failedTurnShowsReasonAndNextStepAndSessionStaysIdle() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-fail-turn");
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new IllegalStateException("模型连接失败：timed out");
      }
    };
    TuiApp app = new TuiApp(DefaultTools.create(), model, cwd, 4, RuntimeConfig.DEFAULTS);
    app.prepareHeadless();
    app.submitText("请继续");
    waitUntilIdle(app);

    String transcript = app.transcriptSnapshot().toString();
    assertTrue(transcript.contains("timed out") || transcript.contains("连接失败"), transcript);
    assertTrue(transcript.contains("地址") || transcript.contains("网络"), transcript);
    assertFalse(app.isBusy());
    assertTrue(app.modelName().equals("mock") || app.modelName().equals(RuntimeConfig.DEFAULTS.model()));
  }

  @Test
  void mockFlagShowsMockEvenWhenConfigHasAnotherModel() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-mock-display");
    TuiApp app = new TuiApp(DefaultTools.create(), new com.agentcode.model.MockModelAdapter(), cwd, 4,
        RuntimeConfig.DEFAULTS.withModel("deepseek-flash"));
    app.applyMockFlag(true);

    assertTrue(app.modelName().equals("mock"));
    assertTrue(app.protocolName().equals("mock"));
  }

  @Test
  void protocolNameShowsConfiguredProtocol() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-protocol-display");
    TuiApp app = new TuiApp(DefaultTools.create(), new com.agentcode.model.MockModelAdapter(), cwd, 4,
        RuntimeConfig.DEFAULTS.withModel("gpt-test").withProtocol(com.agentcode.config.ModelProtocol.OPENAI));

    assertTrue(app.protocolName().equals("openai"));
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
