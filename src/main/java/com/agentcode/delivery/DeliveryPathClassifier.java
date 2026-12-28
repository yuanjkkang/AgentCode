package com.agentcode.delivery;

/**
 * 根据本轮真实用户输入判定日常、询问、进入、继续或退出。
 *
 * <p>不看助手上一句。已经像需求但没说路径时，必须询问，不能按修改轮放行。
 */
public final class DeliveryPathClassifier {
  private static final String[] ASK_MARKERS = {
      "做一项", "做个", "某某需求", "写方案", "走设计", "从 MRD", "从 PRD", "从mrd", "从prd"
  };
  private static final String[] DAILY_MARKERS = {
      "帮我改", "修复这个文件", "按日常", "日常处理", "日常改"
  };

  private DeliveryPathClassifier() {
  }

  public static DeliveryPath classify(String text, boolean deliveryActive, boolean awaitingPathChoice) {
    String value = text == null ? "" : text.trim();
    if (deliveryActive) {
      if (wantsExit(value)) return DeliveryPath.EXIT;
      return DeliveryPath.CONTINUE;
    }
    if (awaitingPathChoice) {
      if (wantsEnter(value)) return DeliveryPath.ENTER;
      if (wantsDaily(value)) return DeliveryPath.DAILY;
      return DeliveryPath.ASK_PATH;
    }
    if (wantsEnter(value)) return DeliveryPath.ENTER;
    if (wantsDaily(value) || looksLikeDailyWork(value)) return DeliveryPath.DAILY;
    if (looksLikeRequirement(value)) return DeliveryPath.ASK_PATH;
    return DeliveryPath.DAILY;
  }

  public static boolean wantsEnter(String text) {
    String value = text == null ? "" : text.trim();
    if (value.startsWith("/deliver") && !value.startsWith("/deliver stop")) return true;
    return value.contains("进入交付") || value.contains("走交付");
  }

  public static boolean wantsExit(String text) {
    String value = text == null ? "" : text.trim();
    return value.contains("退出交付") || value.equals("/deliver stop") || value.startsWith("/deliver stop");
  }

  public static boolean wantsDaily(String text) {
    String value = text == null ? "" : text.trim();
    for (String marker : DAILY_MARKERS) {
      if (value.contains(marker)) return true;
    }
    return false;
  }

  /** 从进入交付的原文里抽出目标。没有目标时返回空串。 */
  public static String extractGoal(String text) {
    String value = text == null ? "" : text.trim();
    if (value.startsWith("/deliver")) {
      String rest = value.substring("/deliver".length()).trim();
      if (rest.equals("stop") || rest.startsWith("stop ")) return "";
      return rest;
    }
    String stripped = value.replace("进入交付", " ").replace("走交付", " ").trim();
    return stripped;
  }

  private static boolean looksLikeDailyWork(String value) {
    return value.contains("帮我改这个文件") || value.contains("这个设计是否合理");
  }

  private static boolean looksLikeRequirement(String value) {
    if (value.contains("需求") && !value.contains("这个设计")) return true;
    for (String marker : ASK_MARKERS) {
      if (value.contains(marker)) return true;
    }
    return false;
  }
}
