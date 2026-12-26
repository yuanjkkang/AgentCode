package com.agentcode.context;

/**
 * 当前会话的上下文估算结果。
 * {@code warningLevel} 保持小写字符串，兼容旧展示和测试。
 */
public record ContextStats(int estimatedTokens, int messageCount, String warningLevel) {
  public ContextWarningLevel level() {
    return ContextWarningLevel.fromWire(warningLevel);
  }
}
