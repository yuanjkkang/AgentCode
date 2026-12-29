package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.mode.PlanConfirmRequest;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.tools.DefaultTools;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.terminal.impl.DumbTerminal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiMarkdownRenderingTest {
  private static final String TABLE = "| 名称 | 说明 |\n|---|---|\n| 甲 | " + "内容".repeat(60) + " |";

  private static TuiApp app(Path cwd) {
    System.setProperty("agentcode.home", cwd.resolve("home").toString());
    TuiApp app = new TuiApp(DefaultTools.create(), new MockModelAdapter(), cwd, 4, RuntimeConfig.DEFAULTS);
    app.prepareHeadless();
    app.clearEntries();
    return app;
  }

  private static Terminal terminal(int width) throws Exception {
    Terminal terminal = new DumbTerminal(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream());
    terminal.setSize(new Size(width, 50));
    return terminal;
  }

  @Test
  void oldSignatureStillWorks() {
    assertTrue(MarkdownRenderer.render("# T").contains(Ansi.BOLD));
    String out = Ansi.stripAnsi(MarkdownRenderer.render(TABLE, 40));
    out.lines().forEach(line -> assertTrue(Ansi.stringDisplayWidth(line) <= 40, line));
  }

  @Test
  void transcriptTableFitsAndFollowsResize(@TempDir Path cwd) throws Exception {
    TuiApp app = app(cwd);
    app.addEntry(new TranscriptEntry.Assistant(app.nextEntryId(), TABLE));
    Terminal terminal = terminal(80);
    var renderer = new TuiRenderer(terminal, new StringWriter(), 1000);
    List<String> wide = renderer.renderTranscriptLines(app);
    assertTrue(wide.stream().anyMatch(line -> line.contains("┼")));
    wide.forEach(line -> assertTrue(Ansi.stringDisplayWidth(line) <= 76, line));
    terminal.setSize(new Size(50, 50));
    renderer.renderTranscriptLines(app).forEach(line -> assertTrue(Ansi.stringDisplayWidth(line) <= 46, line));
  }

  @Test
  void planConfirmUsesMarkdown(@TempDir Path cwd) throws Exception {
    TuiApp app = app(cwd);
    app.pendingPlanConfirm = new TuiApp.PendingPlanConfirm(
        new PlanConfirmRequest("## 步骤\n- **修改** 文件"), new CompletableFuture<>());
    var writer = new StringWriter();
    new TuiRenderer(terminal(100), writer, 1000).render(app);
    String screen = Ansi.stripAnsi(writer.toString());
    assertTrue(screen.contains("• 修改 文件"), screen);
    assertFalse(screen.contains("## 步骤"), screen);
  }
}
