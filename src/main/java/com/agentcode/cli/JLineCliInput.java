package com.agentcode.cli;

import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.Terminal.Signal;
import org.jline.terminal.Terminal.SignalHandler;

/** 交互式终端输入。等待输入时 Ctrl+C 视为 {@code /exit}。 */
final class JLineCliInput implements CliInput {
  private final LineReader reader;
  private final Terminal terminal;
  private SignalHandler previousInterruptHandler;

  JLineCliInput(LineReader reader, Terminal terminal) {
    this.reader = reader;
    this.terminal = terminal;
  }

  @Override
  public String readLine(String prompt) {
    try {
      return reader.readLine(prompt);
    } catch (EndOfFileException ignored) {
      return null;
    } catch (UserInterruptException ignored) {
      return "/exit";
    }
  }

  @Override
  public Terminal terminal() {
    return terminal;
  }

  @Override
  public int terminalWidth() {
    try {
      return terminal.getWidth();
    } catch (RuntimeException ignored) {
      return 0;
    }
  }

  @Override
  public void setInterruptHandler(Runnable handler) {
    previousInterruptHandler = terminal.handle(Signal.INT, signal -> {
      if (handler != null) handler.run();
    });
  }

  @Override
  public void clearInterruptHandler() {
    if (previousInterruptHandler != null) {
      terminal.handle(Signal.INT, previousInterruptHandler);
      previousInterruptHandler = null;
    }
  }

  @Override
  public void close() throws Exception {
    terminal.close();
  }
}
