package com.agentcode.cli;

import java.util.Scanner;

/** 无法创建 JLine 终端时的回退输入，例如测试或管道场景。 */
record ScannerCliInput(Scanner scanner) implements CliInput {
  @Override
  public String readLine(String prompt) {
    System.out.print(prompt);
    return scanner.hasNextLine() ? scanner.nextLine() : null;
  }

  @Override
  public void close() {
    scanner.close();
  }
}
