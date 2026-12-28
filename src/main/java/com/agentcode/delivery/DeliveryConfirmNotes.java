package com.agentcode.delivery;

/** 三端共用的交付确认说明。 */
public final class DeliveryConfirmNotes {
  private DeliveryConfirmNotes() {
  }

  public static String documentPrompt(String stageLabel) {
    return "当前阶段是" + stageLabel + "。请选择：确认正式稿、继续修改、先停在这里。";
  }

  public static String pathPrompt() {
    return "请选择：进入交付，或按日常处理。";
  }

  public static String resumePrompt(String taskShortName) {
    String name = taskShortName == null || taskShortName.isBlank() ? "上次交付" : taskShortName;
    return "存在未收口的交付「" + name + "」。请选择：继续上次交付，或开始新任务。";
  }

  public static String baselinePrompt() {
    return "请确认这些文档是本次基线，或先停在阅读。";
  }

  public static String acceptPrompt() {
    return "请选择：确认完成、继续处理、先停在这里。存在失败场景时不能标成完成。";
  }

  public static String headlessStop() {
    return "当前是无头任务，不能确认正式稿、选择路径或确认收口。请回到 CLI、TUI 或 Web 确认。";
  }
}
