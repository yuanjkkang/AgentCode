package com.agentcode.evaluation;

/** 本轮冻结的策略快照。计数变化只影响下一轮，不改写本轮提示。 */
public record StrategySnapshot(
    boolean checkBeforeEdit,
    boolean narrowTask,
    boolean verifyFailed,
    String verifySummary
) {
  public static final StrategySnapshot NONE = new StrategySnapshot(false, false, false, "");

  public StrategySnapshot {
    verifySummary = verifySummary == null ? "" : verifySummary;
  }

  /** 旧两参构造保持第六期行为。 */
  public StrategySnapshot(boolean checkBeforeEdit, boolean narrowTask) {
    this(checkBeforeEdit, narrowTask, false, "");
  }

  public boolean isEmpty() {
    return !checkBeforeEdit && !narrowTask && !verifyFailed;
  }

  public String promptRequirement() {
    StringBuilder text = new StringBuilder();
    if (checkBeforeEdit) {
      text.append("当前会话最近连续工具失败。先核对相关文件和最近命令输出，再改文件或重跑命令。不要跳过现有模式和审批。");
    }
    if (narrowTask) {
      if (!text.isEmpty()) text.append('\n');
      text.append("本会话自动压缩已较频繁。建议收窄当前任务，先完成更小的目标。");
    }
    if (verifyFailed) {
      if (!text.isEmpty()) text.append('\n');
      text.append("上一轮改后验证失败。先阅读失败摘要，再改相关文件。不要跳过现有模式和审批。");
      if (!verifySummary.isBlank()) {
        text.append('\n').append(verifySummary);
      }
    }
    return text.toString();
  }
}
