package com.agentcode.cli;

import java.util.Scanner;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

/** 打开行读取器，优先使用 JLine，失败时回退到 {@link Scanner}。 */
final class CliInputs {
  private CliInputs() {
  }

  static CliInput open() {
    try {
      Terminal terminal = TerminalBuilder.builder()
          .system(true)
          .build();
      LineReader reader = LineReaderBuilder.builder()
          .terminal(terminal)
          .build();
      return new JLineCliInput(reader, terminal);
    } catch (Exception ignored) {
      return new ScannerCliInput(new Scanner(System.in, CliCharsets.stdinCharset()));
    }
  }
}
