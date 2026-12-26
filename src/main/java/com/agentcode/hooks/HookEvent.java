package com.agentcode.hooks;

/** 钩子时机。配置里的协议字符串停在解析边界。 */
public enum HookEvent {
  PRE_TOOL_USE("PreToolUse"),
  POST_TOOL_USE("PostToolUse"),
  STOP("Stop");

  private final String wireName;

  HookEvent(String wireName) {
    this.wireName = wireName;
  }

  public String wireName() {
    return wireName;
  }

  public static HookEvent fromWire(String value) {
    if (value == null) return null;
    for (HookEvent event : values()) {
      if (event.wireName.equals(value)) return event;
    }
    return null;
  }
}
