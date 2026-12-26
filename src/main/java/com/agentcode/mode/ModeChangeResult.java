package com.agentcode.mode;

/**
 * 一次模式切换的结果。失败时模式保持不变，并给出可展示的原因。
 */
public record ModeChangeResult(boolean changed, AgentMode mode, String message) {
  public static ModeChangeResult ok(AgentMode mode, String message) {
    return new ModeChangeResult(true, mode, message);
  }

  public static ModeChangeResult rejected(AgentMode mode, String message) {
    return new ModeChangeResult(false, mode, message);
  }
}
