package com.agentcode.evaluation;

import com.agentcode.tool.TurnVerificationState;
import com.agentcode.tool.VerificationOutcome;
import com.agentcode.tool.VerificationStatus;

/**
 * 当前会话的策略信号。
 *
 * <p>连续工具失败、自动压缩和改后验证失败按会话累计。本轮开始时冻结提示快照，
 * 本轮内的新计数只影响下一轮。
 */
public final class SessionStrategyState {
  private final String sessionId;
  private final SessionStrategyStore store;
  private int consecutiveToolFailures;
  private int autoCompactCount;
  private boolean failureStrategyActive;
  private boolean compactStrategyActive;
  private boolean pendingRecoveryNotice;
  private boolean verifyFailedActive;
  private boolean pendingVerifyRecoveryNotice;
  private String lastVerifySummary = "";
  private String lastIdleNotice = "";
  private String lastTurnNotice = "";
  private StrategySnapshot turnSnapshot = StrategySnapshot.NONE;
  private boolean turnRecoveryNotice;
  private boolean turnVerifyRecoveryNotice;

  private SessionStrategyState(String sessionId, SessionStrategyStore store, Data data) {
    this.sessionId = sessionId;
    this.store = store;
    restore(data == null ? new Data() : data);
  }

  public static SessionStrategyState inMemory(String sessionId) {
    return new SessionStrategyState(sessionId, null, new Data());
  }

  public static SessionStrategyState load(SessionStrategyStore store, String sessionId) {
    Data data = store == null ? new Data() : store.read(sessionId);
    return new SessionStrategyState(sessionId, store, data);
  }

  public String sessionId() {
    return sessionId;
  }

  public synchronized void recordToolResult(boolean ok) {
    if (ok) {
      if (failureStrategyActive || consecutiveToolFailures >= 2) {
        pendingRecoveryNotice = true;
      }
      consecutiveToolFailures = 0;
      failureStrategyActive = false;
    } else {
      consecutiveToolFailures++;
      pendingRecoveryNotice = false;
      if (consecutiveToolFailures >= 2) failureStrategyActive = true;
    }
    refreshIdleNotice();
    save();
  }

  /** 本轮结束时按最终验证结论更新策略。取消路径不调用。 */
  public synchronized void recordTurnVerification(TurnVerificationState verification) {
    if (verification == null) return;
    if (verification.voidedFail()) return;
    VerificationOutcome outcome = verification.lastOutcome();
    if (outcome == null) return;
    if (outcome.status() == VerificationStatus.FAILED) {
      verifyFailedActive = true;
      lastVerifySummary = outcome.summary();
      pendingVerifyRecoveryNotice = false;
    } else if (outcome.status() == VerificationStatus.PASSED) {
      if (verifyFailedActive) pendingVerifyRecoveryNotice = true;
      verifyFailedActive = false;
    }
    refreshIdleNotice();
    save();
  }

  public synchronized void recordAutoCompact() {
    autoCompactCount++;
    if (autoCompactCount >= 2) compactStrategyActive = true;
    refreshIdleNotice();
    save();
  }

  public synchronized int consecutiveToolFailures() {
    return consecutiveToolFailures;
  }

  /** 冻结本轮提示快照。恢复说明只在下一轮开始时消费一次。 */
  public synchronized void beginTurn() {
    turnSnapshot = new StrategySnapshot(
        failureStrategyActive, compactStrategyActive, verifyFailedActive, lastVerifySummary);
    turnRecoveryNotice = pendingRecoveryNotice && !failureStrategyActive;
    if (turnRecoveryNotice) pendingRecoveryNotice = false;
    turnVerifyRecoveryNotice = pendingVerifyRecoveryNotice && !verifyFailedActive;
    if (turnVerifyRecoveryNotice) pendingVerifyRecoveryNotice = false;
    lastTurnNotice = noticeForTurnStart().display();
    save();
  }

  public synchronized StrategySnapshot turnSnapshot() {
    return turnSnapshot == null ? StrategySnapshot.NONE : turnSnapshot;
  }

  /** 下一轮将使用的快照。初始系统提示和空闲展示读这份，不读本轮已冻结的快照。 */
  public synchronized StrategySnapshot nextTurnSnapshot() {
    return new StrategySnapshot(
        failureStrategyActive, compactStrategyActive, verifyFailedActive, lastVerifySummary);
  }

  public synchronized String promptRequirement() {
    return turnSnapshot().promptRequirement();
  }

  public synchronized StrategyNotice noticeForIdle() {
    return buildNotice(failureStrategyActive, compactStrategyActive, false, verifyFailedActive, false);
  }

  public synchronized StrategyNotice noticeForTurnStart() {
    return buildNotice(
        turnSnapshot.checkBeforeEdit(),
        turnSnapshot.narrowTask(),
        turnRecoveryNotice,
        turnSnapshot.verifyFailed(),
        turnVerifyRecoveryNotice);
  }

  /** 本轮开始前预览说明，不消费恢复标记。真正冻结快照由 {@link #beginTurn()} 完成。 */
  public synchronized StrategyNotice noticeForUpcomingTurn() {
    boolean recovered = pendingRecoveryNotice && !failureStrategyActive;
    boolean verifyRecovered = pendingVerifyRecoveryNotice && !verifyFailedActive;
    return buildNotice(
        failureStrategyActive, compactStrategyActive, recovered, verifyFailedActive, verifyRecovered);
  }

  public synchronized String lastIdleNotice() {
    return lastIdleNotice == null ? "" : lastIdleNotice;
  }

  public synchronized String lastTurnNotice() {
    return lastTurnNotice == null ? "" : lastTurnNotice;
  }

  public synchronized void save() {
    refreshIdleNotice();
    if (store != null) store.write(sessionId, toData());
  }

  private void restore(Data data) {
    consecutiveToolFailures = Math.max(0, data.consecutiveToolFailures);
    autoCompactCount = Math.max(0, data.autoCompactCount);
    failureStrategyActive = data.failureStrategyActive || consecutiveToolFailures >= 2;
    compactStrategyActive = data.compactStrategyActive || autoCompactCount >= 2;
    pendingRecoveryNotice = data.pendingRecoveryNotice;
    verifyFailedActive = data.verifyFailedActive;
    pendingVerifyRecoveryNotice = data.pendingVerifyRecoveryNotice;
    lastVerifySummary = data.lastVerifySummary == null ? "" : data.lastVerifySummary;
    lastIdleNotice = data.lastIdleNotice == null ? "" : data.lastIdleNotice;
    lastTurnNotice = data.lastTurnNotice == null ? "" : data.lastTurnNotice;
    refreshIdleNotice();
  }

  private void refreshIdleNotice() {
    lastIdleNotice = noticeForIdle().display();
  }

  private StrategyNotice buildNotice(
      boolean check,
      boolean narrow,
      boolean recovered,
      boolean verifyFailed,
      boolean verifyRecovered
  ) {
    StringBuilder reason = new StringBuilder();
    StringBuilder prompt = new StringBuilder();
    if (check) {
      reason.append("当前会话连续工具失败。下一轮将先核对相关文件和最近命令输出，再改文件或重跑命令。");
      prompt.append(new StrategySnapshot(true, false).promptRequirement());
    }
    if (narrow) {
      if (!reason.isEmpty()) reason.append('\n');
      reason.append("本会话已多次自动压缩。建议收窄任务后再继续。");
      if (!prompt.isEmpty()) prompt.append('\n');
      prompt.append(new StrategySnapshot(false, true).promptRequirement());
    }
    if (verifyFailed) {
      if (!reason.isEmpty()) reason.append('\n');
      reason.append("改后验证失败。下一轮将先看失败摘要，再改相关文件。也可以恢复本轮开始前的检查点。");
      if (!prompt.isEmpty()) prompt.append('\n');
      prompt.append(new StrategySnapshot(false, false, true, lastVerifySummary).promptRequirement());
    }
    if (recovered && !check) {
      if (!reason.isEmpty()) reason.append('\n');
      reason.append("失败策略已恢复。可按原来方式继续。");
    }
    if (verifyRecovered && !verifyFailed) {
      if (!reason.isEmpty()) reason.append('\n');
      reason.append("验证失败策略已恢复。可按原来方式继续。");
    }
    if (reason.isEmpty()) return StrategyNotice.empty();
    return new StrategyNotice(reason.toString(), "", prompt.toString());
  }

  private Data toData() {
    Data data = new Data();
    data.consecutiveToolFailures = consecutiveToolFailures;
    data.autoCompactCount = autoCompactCount;
    data.failureStrategyActive = failureStrategyActive;
    data.compactStrategyActive = compactStrategyActive;
    data.pendingRecoveryNotice = pendingRecoveryNotice;
    data.verifyFailedActive = verifyFailedActive;
    data.pendingVerifyRecoveryNotice = pendingVerifyRecoveryNotice;
    data.lastVerifySummary = lastVerifySummary;
    data.lastIdleNotice = lastIdleNotice;
    data.lastTurnNotice = lastTurnNotice;
    return data;
  }

  /** 落盘字段。缺省全空，兼容旧会话没有策略文件的情况。 */
  public static final class Data {
    public int consecutiveToolFailures;
    public int autoCompactCount;
    public boolean failureStrategyActive;
    public boolean compactStrategyActive;
    public boolean pendingRecoveryNotice;
    public boolean verifyFailedActive;
    public boolean pendingVerifyRecoveryNotice;
    public String lastVerifySummary;
    public String lastIdleNotice;
    public String lastTurnNotice;
  }
}
