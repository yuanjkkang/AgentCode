package com.agentcode.command;

/**
 * 帮助文本或 TUI 补全菜单中的一条斜杠命令。
 *
 * @param usage 命令写法，例如 {@code /resume <id>}
 * @param description 显示在用法旁边的简短说明
 */
public record SlashCommand(String usage, String description) {
  public SlashCommand {
    if (usage == null || usage.isBlank()) {
      throw new IllegalArgumentException("usage is required");
    }
    if (description == null || description.isBlank()) {
      throw new IllegalArgumentException("description is required");
    }
  }

  /** 用于前缀匹配的命令名，例如 {@code /resume}。 */
  public String name() {
    int space = usage.indexOf(' ');
    return space < 0 ? usage : usage.substring(0, space);
  }
}
