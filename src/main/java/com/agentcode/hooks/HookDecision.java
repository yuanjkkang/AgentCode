package com.agentcode.hooks;

/** 一次前置钩子的结论。拒绝时工具不得执行。 */
public record HookDecision(boolean allowed, String message) {
  public static HookDecision allow(String message) {
    return new HookDecision(true, message == null ? "" : message);
  }

  public static HookDecision deny(String message) {
    return new HookDecision(false, message == null || message.isBlank() ? "钩子拒绝了本次工具调用" : message);
  }
}
