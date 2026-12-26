package com.agentcode.cli;

import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewPrompt;
import com.agentcode.tool.FileReviewRequest;
import java.io.Console;
import java.io.IOException;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/**
 * CLI 的 Diff 审查提示。每次都询问，不记住“以后都接受”。
 *
 * <p>{@code y} 接受，{@code n} 拒绝，{@code f} 拒绝并说明原因。其他输入视为拒绝。
 * 等待输入时轮询取消标记，Ctrl+C 视为拒绝。
 */
final class ConsoleFileReviewPrompt implements FileReviewPrompt {
  private final Terminal terminal;
  private volatile boolean cancelled;

  ConsoleFileReviewPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public FileReviewDecision review(FileReviewRequest request) {
    if (cancelled) return FileReviewDecision.reject("用户停止了本轮");
    try {
      print("即将修改 " + request.file());
      print(preview(request.diff()));
      print("[y] 接受  [n] 拒绝  [f] 拒绝并说明原因: ");
      String answer = readLine();
      if (cancelled) return FileReviewDecision.reject("用户停止了本轮");
      return switch (answer == null ? "" : answer.trim().toLowerCase()) {
        case "y", "yes" -> FileReviewDecision.accept();
        case "f", "feedback" -> {
          print("Feedback for the model: ");
          yield FileReviewDecision.reject(readLine());
        }
        default -> FileReviewDecision.reject(null);
      };
    } catch (IOException error) {
      return FileReviewDecision.reject("无法读取审查输入");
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

  static String preview(String diff) {
    if (diff == null) return "";
    String[] lines = diff.split("\n", -1);
    if (lines.length <= 200) return diff;
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < 200; i++) {
      if (i > 0) out.append('\n');
      out.append(lines[i]);
    }
    out.append("\n[仅展示前 200 行，确认针对整次修改]");
    return out.toString();
  }
}
