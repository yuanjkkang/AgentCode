package com.agentcode.tool;

/**
 * 本轮改后验证状态。不落盘。
 *
 * <p>成功改文件后需要验证。最后一次改文件之后若已有测试结果，就沿用那次结果。
 */
public final class TurnVerificationState {
  private boolean edited;
  private boolean needsVerify;
  private VerificationOutcome lastOutcome;
  private boolean continuedAfterCurrentFail;
  private boolean voidedFail;

  public boolean edited() {
    return edited;
  }

  public boolean needsVerify() {
    return needsVerify;
  }

  public VerificationOutcome lastOutcome() {
    return lastOutcome;
  }

  public boolean continuedAfterCurrentFail() {
    return continuedAfterCurrentFail;
  }

  public boolean voidedFail() {
    return voidedFail;
  }

  public void markEdited() {
    edited = true;
    needsVerify = true;
    continuedAfterCurrentFail = false;
    voidedFail = false;
  }

  public void markTestOutcome(VerificationOutcome outcome) {
    needsVerify = false;
    lastOutcome = outcome;
    voidedFail = false;
  }

  public void markSkipped(VerificationOutcome outcome) {
    needsVerify = false;
    lastOutcome = outcome;
  }

  public void markContinuedAfterFail() {
    continuedAfterCurrentFail = true;
  }

  /** 撤销或恢复检查点后，若没有再次改文件，不再验证，并作废本轮失败结论。 */
  public void markReverted() {
    if (!needsVerify && lastOutcome == null && !edited) return;
    needsVerify = false;
    if (lastOutcome != null && lastOutcome.status() == VerificationStatus.FAILED) {
      voidedFail = true;
      lastOutcome = null;
    }
  }

  public void clearNeedsVerifyWithoutOutcome() {
    needsVerify = false;
  }
}
