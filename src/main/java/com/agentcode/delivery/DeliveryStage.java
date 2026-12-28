package com.agentcode.delivery;

/** 交付阶段。进入后从阅读开始，确认正式稿后才能进入下一阶段。 */
public enum DeliveryStage {
  READ,
  MRD,
  PRD,
  PRODUCT_DESIGN,
  TECHNICAL_DESIGN,
  IMPLEMENT,
  ACCEPT,
  CLOSED;

  /** 文档阶段才允许提交确认正式稿。 */
  public boolean documentStage() {
    return this == MRD || this == PRD || this == PRODUCT_DESIGN || this == TECHNICAL_DESIGN;
  }

  /** 界面展示用的中文名。 */
  public String label() {
    return switch (this) {
      case READ -> "阅读";
      case MRD -> "MRD";
      case PRD -> "PRD";
      case PRODUCT_DESIGN -> "产品设计";
      case TECHNICAL_DESIGN -> "技术设计";
      case IMPLEMENT -> "实现";
      case ACCEPT -> "验收";
      case CLOSED -> "已收口";
    };
  }
}
