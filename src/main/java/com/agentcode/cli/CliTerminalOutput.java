package com.agentcode.cli;

import com.agentcode.render.TerminalMarkdownRenderer;
import com.agentcode.render.TerminalStreamRenderer;
import java.io.Console;

/**
 * 保存当前 CLI 轮次使用的终端排版器。
 *
 * <p>{@link ConsoleAgentListener} 由会话提前创建，这里用进程内唯一的持有者把排版器交给它。
 * 一个 CLI 进程同一时刻只跑一轮。未启用时所有输出保持原文。
 */
final class CliTerminalOutput {
  private static TerminalStreamRenderer stream;
  private static int width = TerminalMarkdownRenderer.DEFAULT_WIDTH;
  private static volatile boolean forced;

  private CliTerminalOutput() {
  }

  static boolean shouldEnable(boolean terminal, String noColor) {
    return terminal && (noColor == null || noColor.isEmpty());
  }

  private static boolean isEnabled() {
    return forced || shouldEnable(isConsoleTerminal(), System.getenv("NO_COLOR"));
  }

  /** Java 22 起输出被重定向时 {@code System.console()} 也可能非空，需要再看 {@code isTerminal()}。 */
  private static boolean isConsoleTerminal() {
    Console console = System.console();
    if (console == null) return false;
    if (Runtime.version().feature() < 22) return true;
    try {
      return Boolean.TRUE.equals(Console.class.getMethod("isTerminal").invoke(console));
    } catch (ReflectiveOperationException | RuntimeException error) {
      return false;
    }
  }

  static int widthOf(CliInput input) {
    int columns = input == null ? 0 : input.terminalWidth();
    return columns > 0 ? columns : TerminalMarkdownRenderer.DEFAULT_WIDTH;
  }

  static void beginTurn(CliInput input) {
    if (isEnabled()) activate(widthOf(input));
  }

  static synchronized void endTurn() {
    flush();
    stream = null;
  }

  static synchronized void activate(int columns) {
    width = columns;
    stream = new TerminalStreamRenderer(columns, true);
  }

  static synchronized boolean isActive() {
    return stream != null;
  }

  static synchronized boolean isStreaming() {
    return stream != null && stream.isActive();
  }

  /** 已排版输出时返回 true；返回 false 时调用方按原文输出。 */
  static synchronized boolean printDelta(String delta) {
    if (stream == null) return false;
    write(stream.append(delta));
    return true;
  }

  /** 输出缓冲内容。返回 true 表示输出停在行中间，调用方需要补换行。 */
  static synchronized boolean flush() {
    if (stream == null) return false;
    String rest = stream.flush();
    write(rest);
    return !rest.isEmpty() && !rest.endsWith("\n");
  }

  static synchronized String format(String text) {
    return stream == null ? text : TerminalMarkdownRenderer.render(text, width, true);
  }

  static String format(String text, CliInput input) {
    return isEnabled() ? TerminalMarkdownRenderer.render(text, widthOf(input), true) : text;
  }

  static void forceEnabledForTest() {
    forced = true;
  }

  static synchronized void reset() {
    stream = null;
    forced = false;
  }

  private static void write(String text) {
    if (text.isEmpty()) return;
    System.out.print(text);
    System.out.flush();
  }
}
