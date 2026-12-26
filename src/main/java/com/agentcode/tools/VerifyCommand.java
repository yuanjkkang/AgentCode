package com.agentcode.tools;

/** 推断出的验证命令。{@code command} 交给 {@code run_command}，{@code display} 给界面展示。 */
public record VerifyCommand(String command, String display) {
  public VerifyCommand {
    command = command == null ? "" : command;
    display = display == null || display.isBlank() ? command : display;
  }
}
