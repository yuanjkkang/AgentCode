package com.agentcode.mode;

/**
 * 根据本轮真实用户输入判定只要评估还是要动手。
 *
 * <p>拿不准时返回 {@link TurnIntent#WORK}，避免拦住日常改文件和搭项目。
 */
public final class TurnIntentClassifier {
  private static final String[] QUESTION_MARKERS = {
      "有没有", "是否", "怎么", "如何", "为什么", "看看", "评估", "审查", "解释", "介绍", "合理"
  };
  private static final String[] MODIFY_MARKERS = {
      "改掉", "改一下", "改了", "修改", "修复", "实现", "落地", "按方案",
      "帮我改", "帮我修", "并改", "并修好", "并修改", "并实现", "并优化",
      "优化一下", "优化掉", "优化这些问题", "搭一个", "搭建", "创建", "删除",
      "提交", "写入", "改成", "加上", "去掉", "替换", "重构", "写一个"
  };

  private TurnIntentClassifier() {
  }

  /** 空白或无法判断时按修改轮处理。 */
  public static TurnIntent classify(String text) {
    String value = text == null ? "" : text.trim();
    if (value.isEmpty()) return TurnIntent.WORK;
    if ("优化".equals(value)) return TurnIntent.WORK;
    boolean asks = looksLikeQuestion(value);
    boolean modifies = hasModifyIntent(value);
    if (asks && !modifies) return TurnIntent.ANSWER;
    return TurnIntent.WORK;
  }

  private static boolean looksLikeQuestion(String value) {
    if (value.endsWith("？") || value.endsWith("?")) return true;
    for (String marker : QUESTION_MARKERS) {
      if (value.contains(marker)) return true;
    }
    return false;
  }

  /** 用户原文是否带有明确的修改要求。 */
  public static boolean hasModifyIntent(String value) {
    if (value == null) return false;
    if (value.contains("把") && value.contains("改")) return true;
    for (String marker : MODIFY_MARKERS) {
      if (value.contains(marker)) return true;
    }
    return false;
  }
}
