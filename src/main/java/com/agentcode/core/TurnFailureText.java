package com.agentcode.core;

/**
 * 把本轮模型失败收成用户能看懂的原因和下一步。
 *
 * <p>三端和无头共用这一份说明。循环只抛出异常，不负责渲染。
 * 说明里若出现当前配置的完整密钥，替换成已隐藏。
 */
public record TurnFailureText(String reason, String nextStep) {
  private static final String HIDDEN = "已隐藏";

  /** 不带密钥上下文时，只按异常原文生成说明。 */
  public static TurnFailureText from(Throwable error) {
    return from(error, null);
  }

  /**
   * 生成失败说明。{@code authToken} 只用于从原因里抹掉完整密钥，不会写进结果。
   */
  public static TurnFailureText from(Throwable error, String authToken) {
    String raw = messageOf(error);
    String reason = redact(raw, authToken);
    return new TurnFailureText(reason, nextStepFor(raw));
  }

  /** CLI 打印和无头标准错误使用的两行文本。 */
  public String display() {
    return reason + System.lineSeparator() + nextStep;
  }

  private static String messageOf(Throwable error) {
    if (error == null) return "本轮失败";
    String message = error.getMessage();
    if (message != null && !message.isBlank()) return message;
    return error.getClass().getSimpleName();
  }

  private static String redact(String text, String authToken) {
    if (text == null) return "";
    if (authToken == null || authToken.isBlank()) return text;
    return text.replace(authToken, HIDDEN);
  }

  private static String nextStepFor(String raw) {
    String lower = raw == null ? "" : raw.toLowerCase();
    if (containsAny(lower, "401", "403", "unauthorized", "forbidden", "未配置", "api key", "apikey",
        "auth token", "密钥")) {
      return "请检查密钥、地址和协议后再发。";
    }
    if (containsAny(lower, "timed out", "timeout", "超时", "连接失败", "connection", "connect",
        "unknown host", "unreachable", "网络")) {
      return "请检查地址和网络后再发。";
    }
    return "请查看原因，必要时改配置或缩小任务后再发。";
  }

  private static boolean containsAny(String text, String... needles) {
    for (String needle : needles) {
      if (text.contains(needle)) return true;
    }
    return false;
  }
}
