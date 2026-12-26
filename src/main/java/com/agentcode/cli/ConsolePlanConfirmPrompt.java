package com.agentcode.cli;

import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmPrompt;
import com.agentcode.mode.PlanConfirmRequest;
import java.io.Console;
import java.io.IOException;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/**
 * CLI 的计划确认提示。展示计划全文后只接受 1、2、3、4。
 *
 * <p>直接回车、其他输入、取消或读失败都视为先停在这里。
 */
final class ConsolePlanConfirmPrompt implements PlanConfirmPrompt {
  private final Terminal terminal;
  private volatile boolean cancelled;

  ConsolePlanConfirmPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public PlanConfirmDecision confirm(PlanConfirmRequest request) {
    if (cancelled) return stop();
    try {
      print("计划全文：");
      print(request.planText() == null ? "" : request.planText());
      print("选 1 之后改文件仍先问路径，再确认 Diff。");
      print("选 2 之后仍确认每一次 Diff。");
      print("[1] 确认并开始执行  [2] 确认并本轮允许编辑  [3] 继续修改计划  [4] 先停在这里: ");
      String answer = readLine();
      if (cancelled) return stop();
      return switch (answer == null ? "" : answer.trim()) {
        case "1" -> new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_ASK);
        case "2" -> new PlanConfirmDecision(PlanConfirmChoice.EXECUTE_EDIT_TURN);
        case "3" -> new PlanConfirmDecision(PlanConfirmChoice.REVISE);
        default -> stop();
      };
    } catch (IOException error) {
      return stop();
    }
  }

  private static PlanConfirmDecision stop() {
    return new PlanConfirmDecision(PlanConfirmChoice.STOP);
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
