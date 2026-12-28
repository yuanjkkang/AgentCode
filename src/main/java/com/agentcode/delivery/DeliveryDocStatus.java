package com.agentcode.delivery;

/** 当前阶段文档状态。只有用户确认后才能变成正式稿。 */
public enum DeliveryDocStatus {
  NONE,
  DRAFT,
  PENDING_CONFIRM,
  OFFICIAL;

  public String label() {
    return switch (this) {
      case NONE -> "无";
      case DRAFT -> "草稿";
      case PENDING_CONFIRM -> "待确认";
      case OFFICIAL -> "正式稿";
    };
  }
}
