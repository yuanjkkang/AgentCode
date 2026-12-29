package com.agentcode.cli;

import com.agentcode.core.AgentLoop;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleGapNoticeTest {
  @Test
  void t27GapNoticeIsPrintedAfterStreaming(@TempDir Path cwd) {
    PermissionManager permissions = new PermissionManager(cwd);
    var model = new MockModelAdapter();
    var session = new CliSession(cwd, permissions,
        new AgentLoop(model, DefaultTools.create(), new ToolContext(cwd, permissions), 4));
    var listener = new ConsoleAgentListener(session, model, cwd);
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    PrintStream original = System.out;
    System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
    try {
      listener.onAssistantDelta("直接说。");
      listener.onProgressMessage("正在补答");
      listener.onAssistantMessage("直接说。\n\n未知路径：\n- B.java\n下一步：先读。\n\n本轮没有形成结论\n已读路径：\n- A.java");
    } finally {
      System.setOut(original);
    }
    String printed = buffer.toString(StandardCharsets.UTF_8);
    assertTrue(printed.contains("直接说。\n[progress] 正在补答"), printed);
    assertTrue(printed.contains("本轮没有形成结论\n已读路径：\n- A.java"), printed);
  }

  @Test
  void gapNoticeAloneIsPrintedAfterStreaming(@TempDir Path cwd) {
    PermissionManager permissions = new PermissionManager(cwd);
    var model = new MockModelAdapter();
    var session = new CliSession(cwd, permissions,
        new AgentLoop(model, DefaultTools.create(), new ToolContext(cwd, permissions), 4));
    var listener = new ConsoleAgentListener(session, model, cwd);
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    PrintStream original = System.out;
    System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
    try {
      listener.onAssistantDelta("直接说。");
      listener.onAssistantMessage("直接说。\n\n本轮没有形成结论\n已读路径：\n- A.java");
    } finally {
      System.setOut(original);
    }
    assertTrue(buffer.toString(StandardCharsets.UTF_8).contains("本轮没有形成结论"));
  }
}
