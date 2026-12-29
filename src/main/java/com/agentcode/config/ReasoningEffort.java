package com.agentcode.config;

import java.util.Locale;

/** 推理强度档位。{@code DEFAULT} 表示不向服务发送该设置。 */
public enum ReasoningEffort {
  DEFAULT, LOW, MEDIUM, HIGH, AUTO;

  public static final String CHOICES = "default|low|medium|high|auto";

  public String protocolValue() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** 只有固定的低中高会写进请求。 */
  public boolean isSent() {
    return this == LOW || this == MEDIUM || this == HIGH;
  }

  /** 无法识别时失败关闭并列出可选值。 */
  public static ReasoningEffort fromProtocolValue(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    for (ReasoningEffort effort : values()) {
      if (effort.protocolValue().equals(normalized)) return effort;
    }
    throw new IllegalArgumentException("无法识别的推理强度：" + normalized
        + "。可用值是 default、low、medium、high、auto。");
  }
}
