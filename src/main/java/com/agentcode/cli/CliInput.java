package com.agentcode.cli;

/**
 * CLI 循环使用的阻塞式行输入。
 * 返回 {@code null} 表示输入结束，会话应退出。
 */
interface CliInput extends AutoCloseable {
  String readLine(String prompt);

  /** 本轮执行期间接管 Ctrl+C。等待输入时仍由 {@link #readLine} 把中断视为退出。 */
  default void setInterruptHandler(Runnable handler) {
  }

  default void clearInterruptHandler() {
  }

  /** 交互式终端；Scanner 回退时返回 {@code null}。 */
  default org.jline.terminal.Terminal terminal() {
    return null;
  }

  /** 已打开终端的列数；取不到时返回 0。 */
  default int terminalWidth() {
    return 0;
  }

  @Override
  void close() throws Exception;
}
