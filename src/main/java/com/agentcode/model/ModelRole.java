package com.agentcode.model;

/** 会话内的模型角色。未单独配置时回退当前会话模型。 */
public enum ModelRole {
  EXPLORE,
  DESIGN,
  IMPLEMENT,
  REVIEW;

  /** 配置文件和命令使用的小写名。 */
  public String configName() {
    return name().toLowerCase();
  }

  public String label() {
    return switch (this) {
      case EXPLORE -> "探索";
      case DESIGN -> "设计";
      case IMPLEMENT -> "实现";
      case REVIEW -> "评审";
    };
  }
}
