package com.agentcode.model;

/**
 * 四类角色配置。缺省全部为空，表示全部回退会话模型。
 */
public record RoleModelSettings(
    RoleModelConfig explore,
    RoleModelConfig design,
    RoleModelConfig implement,
    RoleModelConfig review
) {
  public static final RoleModelSettings NONE = new RoleModelSettings(
      RoleModelConfig.EMPTY, RoleModelConfig.EMPTY, RoleModelConfig.EMPTY, RoleModelConfig.EMPTY);

  public RoleModelSettings {
    if (explore == null) explore = RoleModelConfig.EMPTY;
    if (design == null) design = RoleModelConfig.EMPTY;
    if (implement == null) implement = RoleModelConfig.EMPTY;
    if (review == null) review = RoleModelConfig.EMPTY;
  }

  public RoleModelConfig of(ModelRole role) {
    if (role == null) return RoleModelConfig.EMPTY;
    return switch (role) {
      case EXPLORE -> explore;
      case DESIGN -> design;
      case IMPLEMENT -> implement;
      case REVIEW -> review;
    };
  }

  public RoleModelSettings withExplore(RoleModelConfig explore) {
    return new RoleModelSettings(explore, design, implement, review);
  }

  private static RoleModelConfig pick(RoleModelConfig overlay, RoleModelConfig base) {
    return overlay.configured() || overlay.useSessionModel() ? overlay : base;
  }

  /** 覆盖层里某个角色只要出现配置，就替换该角色；未出现的角色保持原值。 */
  public RoleModelSettings merge(RoleModelSettings overlay) {
    if (overlay == null) return this;
    return new RoleModelSettings(
        pick(overlay.explore, explore),
        pick(overlay.design, design),
        pick(overlay.implement, implement),
        pick(overlay.review, review));
  }
}
