package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.memory.MemoryEntry;
import com.agentcode.memory.MemoryManager;
import com.agentcode.memory.MemoryType;
import com.agentcode.model.ModelAdapter;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiExperienceTest {
  private String previousHome;

  @BeforeEach
  void isolateHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-tui-exp-home").toString());
  }

  @AfterEach
  void restoreHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void experienceShowsInjectedAndCitedBullet() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-exp");
    writeBullet(cwd, "tip-ready", "先读再改");
    ModelAdapter model = messages -> new AgentStep.AssistantStep(
        "按 [bullet:tip-ready] 继续", AgentStep.Kind.FINAL, null);
    TuiApp app = new TuiApp(DefaultTools.create(), model, cwd, 4, RuntimeConfig.DEFAULTS,
        new GitCheckpointService(), new SystemPromptAssembler(new RepoMapService()), new RepoMapService());
    app.prepareHeadless();
    app.submitText("继续改代码");
    waitUntilIdle(app);
    waitForExperience(app, "[bullet:tip-ready]");

    app.submitText("/experience");
    String transcript = app.transcriptSnapshot().toString();
    assertTrue(transcript.contains("注入"), transcript);
    assertTrue(transcript.contains("[bullet:tip-ready]"), transcript);
    assertTrue(transcript.contains("引用"), transcript);
  }

  @Test
  void helpListsExperience() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-exp-help");
    TuiApp app = new TuiApp(DefaultTools.create(), new com.agentcode.model.MockModelAdapter(), cwd, 4,
        RuntimeConfig.DEFAULTS);
    app.prepareHeadless();
    app.submitText("/help");
    String transcript = app.transcriptSnapshot().toString();
    assertTrue(transcript.contains("/experience"), transcript);
  }

  private static void writeBullet(Path cwd, String id, String title) {
    Instant now = Instant.now();
    new MemoryManager(cwd.resolve(".agentcode/bullets")).overwrite(new MemoryEntry(
        id, MemoryType.PROJECT, title, cwd.toString(), List.of("reflection"),
        now, now, title, cwd.resolve(".agentcode/bullets/" + id + ".md"),
        id, 1, 0, "strategies"));
  }

  private static void waitUntilIdle(TuiApp app) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (!app.isBusy()) return;
      Thread.sleep(20);
    }
    throw new AssertionError("TUI 本轮在超时前没有结束");
  }

  private static void waitForExperience(TuiApp app, String needle) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (app.experienceView().contains(needle)) return;
      Thread.sleep(20);
    }
    throw new AssertionError("经验链没有出现 " + needle + ": " + app.experienceView());
  }
}
