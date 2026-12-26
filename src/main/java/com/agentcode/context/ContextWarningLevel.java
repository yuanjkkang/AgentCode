package com.agentcode.context;

/**
 * 上下文占用等级。
 *
 * <p>对外仍通过 {@link ContextStats#warningLevel()} 返回小写名称，避免旧调用方改协议。
 */
public enum ContextWarningLevel {
  OK,
  WARNING,
  CRITICAL,
  BLOCKED;

  public String wireName() {
    return name().toLowerCase();
  }

  public boolean needsFullCompact() {
    return this == CRITICAL || this == BLOCKED;
  }

  public static ContextWarningLevel fromRatio(double ratio) {
    if (ratio >= 0.95) return BLOCKED;
    if (ratio >= 0.8) return CRITICAL;
    if (ratio >= 0.6) return WARNING;
    return OK;
  }

  public static ContextWarningLevel fromWire(String warningLevel) {
    if (warningLevel == null || warningLevel.isBlank()) return OK;
    return switch (warningLevel) {
      case "warning" -> WARNING;
      case "critical" -> CRITICAL;
      case "blocked" -> BLOCKED;
      default -> OK;
    };
  }
}
