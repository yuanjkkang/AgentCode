package com.agentcode.cli;

import com.agentcode.permissions.ConsolePermissionPrompt;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionKind;
import com.agentcode.permissions.PermissionPrompt;
import com.agentcode.permissions.PermissionRequest;
import com.agentcode.permissions.PermissionResponse;
import java.io.IOException;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/**
 * CLI 权限询问。等待输入时轮询取消标记，这样 Ctrl+C 可以视为拒绝并结束本轮。
 *
 * <p>没有 JLine 终端时回退到 {@link ConsolePermissionPrompt}。
 */
final class CliPermissionPrompt implements PermissionPrompt {
  private final Terminal terminal;
  private final ConsolePermissionPrompt fallback = new ConsolePermissionPrompt();
  private volatile boolean cancelled;

  CliPermissionPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public PermissionDecision ask(PermissionRequest request) {
    return askDetailed(request).decision();
  }

  @Override
  public PermissionResponse askDetailed(PermissionRequest request) {
    if (cancelled) return deny();
    if (terminal == null) return fallback.askDetailed(request);
    try {
      terminal.writer().printf("%s%nScope: %s%n", request.summary(), request.scope());
      boolean edit = request.kind() == PermissionKind.EDIT;
      terminal.writer().print(edit
          ? "[o] 仅这次, [a] 始终允许, [t] 本轮允许这个文件, [e] 本轮允许编辑所有文件, [f] 拒绝并反馈, [d] 拒绝: "
          : "[o] allow once, [a] allow always, [t] allow this turn, [f] reject with feedback, [d] deny: ");
      terminal.writer().flush();
      String answer = readLine();
      if (cancelled) return deny();
      return switch (answer == null ? "" : answer.trim().toLowerCase()) {
        case "o", "once" -> new PermissionResponse(PermissionDecision.ALLOW_ONCE);
        case "a", "always" -> new PermissionResponse(PermissionDecision.ALLOW_ALWAYS);
        case "t", "turn" -> new PermissionResponse(PermissionDecision.ALLOW_TURN);
        case "e", "edit-all", "all" -> edit
            ? new PermissionResponse(PermissionDecision.ALLOW_ALL_TURN)
            : deny();
        case "f", "feedback" -> {
          terminal.writer().print("Feedback for the model: ");
          terminal.writer().flush();
          String feedback = readLine();
          yield cancelled
              ? deny()
              : new PermissionResponse(PermissionDecision.DENY_WITH_FEEDBACK, feedback);
        }
        default -> deny();
      };
    } catch (IOException error) {
      return deny();
    }
  }

  private String readLine() throws IOException {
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

  private static PermissionResponse deny() {
    return new PermissionResponse(PermissionDecision.DENY_ONCE);
  }
}
