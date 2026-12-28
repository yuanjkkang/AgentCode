package com.agentcode.delivery;

import java.util.List;

/**
 * 当前会话的交付快照。不可变，变更时由控制器生成新快照。
 *
 * <p>{@code ASK_PATH} 时 {@code active} 仍为假，但 {@code turnPath} 必须带上询问路径，
 * 否则运行时无法拦截写入。产品设计和技术设计的正式稿标记必须随快照保存，
 * 否则恢复后无法继续拦截未确认就改代码。
 */
public record DeliverySessionState(
    boolean active,
    String goalText,
    String pendingGoalText,
    String taskShortName,
    DeliveryStage stage,
    DeliveryDocStatus docStatus,
    String currentDocPath,
    String docRoot,
    boolean skipMrd,
    boolean combinedPrd,
    List<String> baselinePaths,
    boolean baselineConfirmed,
    int mustFixCount,
    int shouldFixCount,
    boolean reviewRecorded,
    List<AcceptanceItem> acceptanceItems,
    boolean hasFailedAcceptance,
    String lastExitedTask,
    String lastExitedRoot,
    DeliveryStage lastExitedStage,
    DeliveryPath turnPath,
    boolean awaitingPathChoice,
    boolean awaitingResumeChoice,
    boolean mapReady,
    boolean productDesignOfficial,
    boolean technicalDesignOfficial
) {
  public static DeliverySessionState idle() {
    return new DeliverySessionState(
        false, "", "", "", DeliveryStage.READ, DeliveryDocStatus.NONE, "", "",
        true, false, List.of(), false, 0, 0, false, List.of(), false,
        "", "", null, DeliveryPath.DAILY, false, false, false, false, false);
  }

  public DeliverySessionState {
    goalText = n(goalText);
    pendingGoalText = n(pendingGoalText);
    taskShortName = n(taskShortName);
    currentDocPath = n(currentDocPath);
    docRoot = n(docRoot);
    lastExitedTask = n(lastExitedTask);
    lastExitedRoot = n(lastExitedRoot);
    if (stage == null) stage = DeliveryStage.READ;
    if (docStatus == null) docStatus = DeliveryDocStatus.NONE;
    if (turnPath == null) turnPath = DeliveryPath.DAILY;
    baselinePaths = baselinePaths == null ? List.of() : List.copyOf(baselinePaths);
    acceptanceItems = acceptanceItems == null ? List.of() : List.copyOf(acceptanceItems);
  }

  public boolean hasUnclosedExit() {
    return !lastExitedTask.isBlank();
  }

  private static String n(String value) {
    return value == null ? "" : value;
  }
}
