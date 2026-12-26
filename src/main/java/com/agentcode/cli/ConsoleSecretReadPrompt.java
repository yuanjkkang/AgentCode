package com.agentcode.cli;

import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.fs.SecretReadRequest;
import java.io.Console;
import java.io.IOException;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/**
 * CLI 的配置文件本次读取提示。只接受明确同意。
 *
 * <p>直接回车、其他输入、取消或读失败都视为拒绝，不返回文件内容。
 */
final class ConsoleSecretReadPrompt implements SecretReadPrompt {
  private final Terminal terminal;
  private volatile boolean cancelled;

  ConsoleSecretReadPrompt(Terminal terminal) {
    this.terminal = terminal;
  }

  void reset() {
    cancelled = false;
  }

  void cancel() {
    cancelled = true;
  }

  @Override
  public SecretReadDecision confirm(SecretReadRequest request) {
    if (cancelled) return SecretReadDecision.deny();
    try {
      String path = request == null || request.path() == null ? "配置文件" : request.path();
      print(path + " 未发现认证字段。允许本次读取后，内容将进入对话。");
      print("[y] 允许本次读取  [n] 拒绝: ");
      String answer = readLine();
      if (cancelled) return SecretReadDecision.deny();
      return "y".equalsIgnoreCase(answer == null ? "" : answer.trim())
          ? SecretReadDecision.allow()
          : SecretReadDecision.deny();
    } catch (IOException error) {
      return SecretReadDecision.deny();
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
