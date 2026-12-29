package com.agentcode.cli;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentStep;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliTerminalOutputTest {
  @TempDir Path cwd;
  private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
  private PrintStream original;
  private String previousHome;
  private CliSession session;
  private ConsoleAgentListener listener;

  @BeforeEach
  void setUp() {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", cwd.resolve("home").toString());
    var permissions = new PermissionManager(cwd);
    var model = new MockModelAdapter();
    session = new CliSession(cwd, permissions,
        new AgentLoop(model, DefaultTools.create(), new ToolContext(cwd, permissions), 4));
    listener = new ConsoleAgentListener(session, model, cwd);
    original = System.out;
    System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
  }

  @AfterEach
  void tearDown() {
    System.setOut(original);
    CliTerminalOutput.reset();
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  private String printed() {
    return buffer.toString(StandardCharsets.UTF_8).replaceAll("\033\\[[0-9;]*m", "");
  }

  @Test
  void enabledOnlyOnTerminalWithoutNoColor() {
    assertTrue(CliTerminalOutput.shouldEnable(true, null));
    assertTrue(CliTerminalOutput.shouldEnable(true, ""));
    assertFalse(CliTerminalOutput.shouldEnable(true, "1"));
    assertFalse(CliTerminalOutput.shouldEnable(false, null));
  }

  @Test
  void rawOutputWhenInactive() {
    listener.onAssistantDelta("**raw**");
    assertEquals("**raw**", printed());
    assertEquals("**raw**", CliTerminalOutput.format("**raw**", new NoopInput()));
  }

  @Test
  void widthFallsBackTo100() {
    assertEquals(100, CliTerminalOutput.widthOf(new NoopInput()));
  }

  @Test
  void outputEventsFlushBuffer() {
    List<Runnable> events = List.of(
        () -> listener.onProgressMessage("p"),
        () -> listener.onToolStart("read_file", null),
        () -> listener.onToolResult("read_file", "ok", false),
        () -> listener.onTurnActivity("running_tool", "x", 1, 0),
        () -> listener.onVerifyStart("mvn test"),
        () -> listener.onAssistantMessage("done"));
    for (Runnable event : events) {
      buffer.reset();
      CliTerminalOutput.activate(80);
      listener.onAssistantDelta("**held**");
      assertEquals("", printed());
      event.run();
      assertTrue(printed().startsWith("held\n"), printed());
    }
  }

  @Test
  void heartbeatDuringStreamDoesNotSplitTable() {
    CliTerminalOutput.activate(80);
    listener.onAssistantDelta("| a | b |\n|---|---|\n");
    listener.onTurnActivity("waiting_model", "", 0, 3000);
    assertEquals("", printed());
    listener.onAssistantDelta("| 1 | 2 |");
    listener.onAssistantMessage("x");
    assertTrue(printed().contains("a │ b"), printed());
    assertTrue(printed().contains("1 │ 2"), printed());
  }

  @Test
  void appendedNoticeIsRendered() {
    CliTerminalOutput.activate(80);
    listener.onAssistantDelta("answer");
    listener.onAssistantMessage("answer\n\n未知路径：\n- B.java\n下一步：先读。");
    assertEquals("answer\n未知路径：\n• B.java\n下一步：先读。\n", printed());
  }

  @Test
  void nonStreamedAnswerIsRendered() throws Exception {
    CliTerminalOutput.forceEnabledForTest();
    runTurn(messages -> new AgentStep.AssistantStep("**final** answer", AgentStep.Kind.FINAL, null));
    assertTrue(printed().contains("final answer"), printed());
    assertFalse(printed().contains("**final**"), printed());
  }

  @Test
  void failedTurnFlushesBeforeFailure() throws Exception {
    CliTerminalOutput.forceEnabledForTest();
    runTurn(messages -> {
      listener.onAssistantDelta("**partial**");
      throw new IllegalStateException("boom-failure");
    });
    String text = printed();
    assertTrue(text.contains("partial\n"), text);
    assertTrue(text.indexOf("partial") < text.indexOf("boom-failure"), text);
    assertFalse(CliTerminalOutput.isActive());
  }

  private void runTurn(com.agentcode.model.ModelAdapter model) throws Exception {
    session.config = RuntimeConfig.DEFAULTS;
    session.turns = new CliTurnExecutor(new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 4));
    AgentCodeCli.runUserTurn(session, "请继续", new NoopInput());
  }

  private static final class NoopInput implements CliInput {
    @Override
    public String readLine(String prompt) {
      return null;
    }

    @Override
    public void close() {
    }
  }
}
