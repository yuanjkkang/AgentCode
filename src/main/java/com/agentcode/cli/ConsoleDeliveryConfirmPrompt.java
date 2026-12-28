package com.agentcode.cli;

import com.agentcode.delivery.DeliveryConfirmChoice;
import com.agentcode.delivery.DeliveryConfirmDecision;
import com.agentcode.delivery.DeliveryConfirmNotes;
import com.agentcode.delivery.DeliveryConfirmPrompt;
import com.agentcode.delivery.DeliveryConfirmRequest;
import java.io.Console;
import java.io.IOException;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/** CLI 的交付确认提示。取消或无效输入视为先停在这里。 */
final class ConsoleDeliveryConfirmPrompt implements DeliveryConfirmPrompt {
  private final Terminal terminal;
  private volatile boolean cancelled;

  ConsoleDeliveryConfirmPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public DeliveryConfirmDecision confirm(DeliveryConfirmRequest request) {
    if (cancelled) return stop();
    try {
      print(request == null ? "" : request.title());
      print(request == null ? "" : request.body());
      print(options(request));
      String answer = readLine();
      if (cancelled) return stop();
      return new DeliveryConfirmDecision(choiceOf(request, answer));
    } catch (IOException error) {
      return stop();
    }
  }

  private static String options(DeliveryConfirmRequest request) {
    String kind = request == null ? "document" : request.kind();
    return switch (kind) {
      case "path" -> "[1] 进入交付  [2] 按日常处理  [3] 先停在这里: ";
      case "resume" -> "[1] 继续上次交付  [2] 开始新任务  [3] 先停在这里: ";
      case "baseline" -> "[1] 确认这些文档是本次基线  [2] 先停在阅读: ";
      case "accept" -> "[1] 确认完成  [2] 继续处理  [3] 先停在这里: ";
      default -> "[1] 确认正式稿  [2] 继续修改  [3] 先停在这里: ";
    };
  }

  private static DeliveryConfirmChoice choiceOf(DeliveryConfirmRequest request, String answer) {
    String kind = request == null ? "document" : request.kind();
    String value = answer == null ? "" : answer.trim();
    return switch (kind) {
      case "path" -> switch (value) {
        case "1" -> DeliveryConfirmChoice.ENTER;
        case "2" -> DeliveryConfirmChoice.DAILY;
        default -> DeliveryConfirmChoice.STOP;
      };
      case "resume" -> switch (value) {
        case "1" -> DeliveryConfirmChoice.RESUME;
        case "2" -> DeliveryConfirmChoice.NEW_TASK;
        default -> DeliveryConfirmChoice.STOP;
      };
      case "baseline" -> "1".equals(value) ? DeliveryConfirmChoice.CONFIRM_BASELINE : DeliveryConfirmChoice.STOP;
      case "accept" -> switch (value) {
        case "1" -> DeliveryConfirmChoice.CLOSE;
        case "2" -> DeliveryConfirmChoice.REVISE;
        default -> DeliveryConfirmChoice.STOP;
      };
      default -> switch (value) {
        case "1" -> DeliveryConfirmChoice.CONFIRM;
        case "2" -> DeliveryConfirmChoice.REVISE;
        default -> DeliveryConfirmChoice.STOP;
      };
    };
  }

  private static DeliveryConfirmDecision stop() {
    return new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP);
  }

  private void print(String text) throws IOException {
    if (terminal != null) {
      terminal.writer().println(text == null ? "" : text);
      terminal.writer().flush();
      return;
    }
    System.out.println(text == null ? "" : text);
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
