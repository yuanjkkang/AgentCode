package com.agentcode.cli;

import com.agentcode.context.CompactService;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.ChatMessage;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.VerificationOutcome;
import com.agentcode.model.ModelAdapter;
import com.agentcode.reflection.ReflectionService;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * {@link AgentLoop} 的 CLI 观察者。打印流式 token 和工具进度，
 * 持久化自动压缩，并在输入线程之外做回合结束后的反思。
 */
final class ConsoleAgentListener implements AgentLoopListener {
  private final CliSession session;
  private final ModelAdapter model;
  private final Path cwd;
  private String lastCommandOutput = "";
  private boolean midStream;

  ConsoleAgentListener(CliSession session, ModelAdapter model, Path cwd) {
    this.session = session;
    this.model = model;
    this.cwd = cwd;
  }

  /** 打印其他内容前先放出排版缓冲，保证先后顺序。未启用排版时不做任何事。 */
  private void flushRendered() {
    if (!CliTerminalOutput.isActive()) return;
    if (CliTerminalOutput.flush()) System.out.println();
    midStream = false;
  }

  @Override
  public void onAutoCompact(CompactService.CompactResult result) {
    flushRendered();
    session.persistAutoCompact(result);
    System.out.println("[compact] summarized " + result.removedCount()
        + " messages (" + result.tokensBefore() + " -> " + result.tokensAfter() + " est tokens)");
  }

  @Override
  public void onProgressMessage(String content) {
    if (content != null && !content.isBlank()) {
      flushRendered();
      // 补答进度紧跟在已流出的正文之后，先换行。
      if (midStream) System.out.println();
      midStream = false;
      System.out.println("[progress] " + content);
    }
  }

  @Override
  public void onAssistantDelta(String delta) {
    if (delta != null && !delta.isEmpty()) {
      session.consoleStreamedThisTurn = true;
      midStream = !delta.endsWith("\n");
      if (!CliTerminalOutput.printDelta(delta)) System.out.print(delta);
    }
  }

  @Override
  public void onAssistantMessage(String content) {
    if (session.consoleStreamedThisTurn) {
      CliTerminalOutput.flush();
      System.out.println();
      midStream = false;
      // 流式先展示模型原文。本轮结束时若循环补了未知路径或未形成结论说明，再追加同一段补记。
      if (content != null) {
        int at = content.indexOf("未知路径：");
        int gap = content.lastIndexOf(com.agentcode.core.AnswerGapChecker.GAP_HEADER + "\n已读路径：");
        if (gap >= 0 && (at < 0 || gap < at)) at = gap;
        if (at >= 0) System.out.println(CliTerminalOutput.format(content.substring(at)));
      }
    }
  }

  @Override
  public void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {
    // 模型调用 3 秒后的等待提示可能落在流式中途。此时冲刷会拆开表格、图和代码块，
    // 而正文已经在输出，这条提示已经过时，直接略过。
    if ("waiting_model".equals(phase) && CliTerminalOutput.isStreaming()) return;
    flushRendered();
    midStream = false;
    System.out.println("[activity] " + (elapsedMillis / 1000) + "s tools=" + toolCalls
        + " " + activityLabel(phase, detail));
  }

  @Override
  public void onToolStart(String toolName, com.fasterxml.jackson.databind.JsonNode input) {
    flushRendered();
    midStream = false;
    System.out.println("[tool] " + toolName + " started");
  }

  @Override
  public void onToolResult(String toolName, String output, boolean isError) {
    flushRendered();
    String status = isError ? "failed" : "completed";
    int chars = output == null ? 0 : output.length();
    System.out.println("[tool] " + toolName + " " + status + " (" + chars + " chars)");
    if (isError && output != null && !output.isBlank()) {
      System.out.println(output);
    }
    lastCommandOutput = "run_command".equals(toolName) && output != null ? output : "";
  }

  static String activityLabel(String phase, String detail) {
    if ("running_tool".equals(phase)) return "正在执行 " + (detail == null ? "" : detail);
    if ("compacting".equals(phase)) return "正在压缩上下文";
    return "正在等待模型";
  }

  @Override
  public void onVerifyStart(String command) {
    flushRendered();
    System.out.println("[verify] 正在验证：" + (command == null ? "" : command));
  }

  @Override
  public void onVerifyResult(VerificationOutcome outcome) {
    if (outcome == null) return;
    flushRendered();
    System.out.println(outcome.display());
  }

  @Override
  public void onTestResult(TestRunResult result) {
    if (result == null) return;
    flushRendered();
    if (lastCommandOutput != null && !lastCommandOutput.isBlank()) {
      System.out.println(lastCommandOutput);
    }
    System.out.println(result.displayLine());
    if (!result.passed() && result.summary() != null && !result.summary().isBlank()
        && !"测试失败".equals(result.summary())
        && (lastCommandOutput == null || !lastCommandOutput.contains(result.summary()))) {
      System.out.println(result.summary());
    }
  }

  @Override
  public void onTurnComplete(List<ChatMessage> allMessages, int turnStartIndex) {
    flushRendered();
    var messages = List.copyOf(allMessages);
    CompletableFuture.runAsync(() -> {
      try {
        var reflection = ReflectionService.reflectTurn(messages, model, cwd, turnStartIndex, null);
        reflection.entry().ifPresent(memory -> System.out.println("[reflection] " + memory.title()));
        if (session.experience != null) session.experience.completeTurn(reflection);
      } catch (Exception error) {
        System.err.println("[reflection] error: " + error.getMessage());
      }
    });
  }
}
