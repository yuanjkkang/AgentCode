package com.agentcode.cli;

import com.agentcode.tools.TurnReviewDecision;
import com.agentcode.tools.TurnReviewPrompt;
import com.agentcode.tools.TurnReviewRequest;
import java.io.Console;
import java.io.IOException;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/**
 * CLI 的本轮 Diff 审查提示。列出改动文件，询问接受或撤销。
 *
 * <p>直接回车、其他输入、取消或读失败都视为接受。
 */
final class ConsoleTurnReviewPrompt implements TurnReviewPrompt {
  private final Terminal terminal;
  private volatile boolean cancelled;

  ConsoleTurnReviewPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public TurnReviewDecision review(TurnReviewRequest request) {
    if (cancelled) return TurnReviewDecision.accept();
    try {
      print("本轮改动如下：");
      for (java.nio.file.Path file : request.changedFiles()) {
        print("  " + file);
      }
      if (request.canUndo()) {
        print("[y] 接受  [u] 撤销本轮  (回车视为接受): ");
      } else {
        print("[y] 接受  (无可用检查点，无法撤销。回车视为接受): ");
      }
      String answer = readLine();
      if (cancelled) return TurnReviewDecision.accept();
      String trimmed = answer == null ? "" : answer.trim().toLowerCase();
      if ("u".equals(trimmed) && request.canUndo()) return TurnReviewDecision.undo();
      return TurnReviewDecision.accept();
    } catch (IOException error) {
      return TurnReviewDecision.accept();
    }
  }

  private void print(String text) throws IOException {
    if (terminal != null) {
      terminal.writer().println(text);
      terminal.writer().flush();
      return;
    }
    System.out.println(text);
  }

  private String readLine() throws IOException {
    if (terminal == null) {
      Console console = System.console();
      return console == null ? "" : console.readLine();
    }
    NonBlockingReader reader = terminal.reader();
    StringBuilder line = new StringBuilder();
    while (!cancelled) {
      int next = reader.read(200);
      if (next == NonBlockingReader.READ_EXPIRED) continue;
      if (next < 0) return line.toString();
      if (next == '\n' || next == '\r') {
        terminal.writer().println();
        terminal.writer().flush();
        return line.toString();
      }
      if (next == 3) {
        cancel();
        return "";
      }
      line.append((char) next);
    }
    return "";
  }
}
