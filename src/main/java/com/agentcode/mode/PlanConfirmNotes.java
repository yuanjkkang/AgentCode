package com.agentcode.mode;

/**
 * CLI、TUI、Web 共用的计划确认说明。文案必须与现行确认规则一致。
 */
public final class PlanConfirmNotes {
  private PlanConfirmNotes() {
  }

  /** 三端展示同一段说明，避免各写一份过期规则。 */
  public static String text() {
    return "选确认并开始执行后，按改前询问执行：工作区内改文件直接写入，本轮结束后集中审查 Diff。"
        + "选确认并本轮允许编辑后，本轮结束不强制审查 Diff。"
        + "删除、联网和外部路径仍会询问。";
  }
}
