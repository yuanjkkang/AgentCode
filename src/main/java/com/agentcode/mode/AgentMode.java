package com.agentcode.mode;

/**
 * 会话同一时刻只暴露一个当前模式。
 *
 * <p>枚举值保持英文稳定，界面显示中文名。
 */
public enum AgentMode {
  PLAN("计划", "plan"),
  READONLY("只读", "readonly"),
  ASK("改前询问", "ask"),
  EDIT_TURN("本轮允许编辑", "edit"),
  ASK_ALL("全部询问", "ask-all");

  private final String label;
  private final String commandName;

  AgentMode(String label, String commandName) {
    this.label = label;
    this.commandName = commandName;
  }

  /** 界面和拒绝文案使用的中文名。 */
  public String label() {
    return label;
  }

  /** {@code /mode} 参数使用的小写短名。 */
  public String commandName() {
    return commandName;
  }

  /** 解析 {@code /mode} 参数。无法识别时返回 {@code null}。 */
  public static AgentMode fromCommandName(String raw) {
    if (raw == null || raw.isBlank()) return null;
    String name = raw.trim().toLowerCase();
    for (AgentMode mode : values()) {
      if (mode.commandName.equals(name) || mode.name().equalsIgnoreCase(name)) {
        return mode;
      }
    }
    return null;
  }
}
