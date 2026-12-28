package com.agentcode.cli;

import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalPrompt;
import com.agentcode.permissions.CommandApprovalRequest;
import java.io.Console;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/**
 * CLI 的命令合并确认。一次展示命令、网络和外部路径。
 *
 * <p>直接回车、其他输入、取消或读失败都视为拒绝。
 */
final class ConsoleCommandApprovalPrompt implements CommandApprovalPrompt {
  private final Terminal terminal;
  private volatile boolean cancelled;

  ConsoleCommandApprovalPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public CommandApprovalDecision approve(CommandApprovalRequest request) {
    if (cancelled || request == null) return CommandApprovalDecision.deny();
    try {
      print(summary(request));
      if (request.networkHosts().size() > 1) {
        print("输入 y 允许本次列出的全部主机和路径，输入编号只记住对应主机，例如 1，或输入 n 拒绝: ");
      } else if (request.canRemember()) {
        print("[y] 允许本次  [t] 本轮允许这条命令  [a] 始终允许这条命令  [n] 拒绝: ");
      } else {
        print("[y] 允许本次请求  [n] 拒绝: ");
      }
      String answer = readLine();
      if (cancelled) return CommandApprovalDecision.deny();
      return decisionFromAnswer(request, answer);
    } catch (IOException error) {
      return CommandApprovalDecision.deny();
    }
  }

  static CommandApprovalDecision decisionFromAnswer(CommandApprovalRequest request, String answer) {
    String trimmed = answer == null ? "" : answer.trim();
    if ("y".equalsIgnoreCase(trimmed) || "yes".equalsIgnoreCase(trimmed)) {
      return new CommandApprovalDecision(
          true,
          request.networkHosts(),
          request.needsNetwork() && request.networkHosts().isEmpty(),
          request.outsidePaths(),
          com.agentcode.permissions.CommandRemember.NONE);
    }
    if ("t".equalsIgnoreCase(trimmed) && request.canRemember()) {
      return new CommandApprovalDecision(
          true,
          request.networkHosts(),
          request.needsNetwork() && request.networkHosts().isEmpty(),
          request.outsidePaths(),
          com.agentcode.permissions.CommandRemember.TURN);
    }
    if ("a".equalsIgnoreCase(trimmed) && request.canRemember()) {
      return new CommandApprovalDecision(
          true,
          request.networkHosts(),
          request.needsNetwork() && request.networkHosts().isEmpty(),
          request.outsidePaths(),
          com.agentcode.permissions.CommandRemember.ALWAYS);
    }
    if (request.networkHosts().size() > 1 && trimmed.matches("[0-9]+(?:\\s*,\\s*[0-9]+)*")) {
      java.util.LinkedHashSet<String> selected = new java.util.LinkedHashSet<>();
      for (String token : trimmed.split(",")) {
        int index = Integer.parseInt(token.trim()) - 1;
        if (index < 0 || index >= request.networkHosts().size()) {
          return CommandApprovalDecision.deny();
        }
        selected.add(request.networkHosts().get(index));
      }
      if (selected.isEmpty()) return CommandApprovalDecision.deny();
      // 编号只记住对应主机。外部路径仍要用户明确允许本次请求后才放开。
      return new CommandApprovalDecision(true, List.copyOf(selected), false, List.of(),
          com.agentcode.permissions.CommandRemember.NONE);
    }
    return CommandApprovalDecision.deny();
  }

  static String summary(CommandApprovalRequest request) {
    StringBuilder text = new StringBuilder();
    text.append("命令：").append(request.commandSignature());
    if (request.needsCommandApproval()) {
      text.append("\n需要确认：").append(request.commandDanger().isBlank()
          ? request.commandSignature() : request.commandDanger());
    }
    if (request.needsNetwork()) {
      if (request.networkHosts().isEmpty()) {
        text.append("\n需要网络");
      } else {
        text.append("\n需要访问主机：");
        for (int i = 0; i < request.networkHosts().size(); i++) {
          if (i > 0) text.append(", ");
          text.append(i + 1).append(") ").append(request.networkHosts().get(i));
        }
        text.append("\n允许后本会话记住这些主机，但不会按数据包过滤主机名。本次列出的主机都允许后，命令才会执行。");
      }
    }
    if (!request.outsidePaths().isEmpty()) {
      text.append("\n需要写入工作区外路径：");
      List<String> paths = new ArrayList<>();
      for (Path path : request.outsidePaths()) paths.add(path.toString());
      text.append(String.join(", ", paths));
    }
    return text.toString();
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
