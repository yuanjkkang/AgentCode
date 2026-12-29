package com.agentcode.model;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.tool.ToolRegistry;
import java.util.EnumMap;
import java.util.Map;

/**
 * 按角色创建或复用模型适配器。未配置时返回会话适配器。
 *
 * <p>角色单独配置了无法识别的协议时，该角色视为不可用，由调用方按角色失败处理。
 */
public class RoleModelRegistry {
  private final RuntimeConfig sessionConfig;
  private final ToolRegistry tools;
  private final boolean mockFlag;
  private final ModelAdapter sessionAdapter;
  private ModelAdapter exploreAdapter;
  private final Map<ModelRole, ModelAdapter> cache = new EnumMap<>(ModelRole.class);

  public RoleModelRegistry(
      RuntimeConfig sessionConfig,
      ToolRegistry tools,
      boolean mockFlag,
      ModelAdapter sessionAdapter
  ) {
    this.sessionConfig = sessionConfig == null ? RuntimeConfig.DEFAULTS : sessionConfig;
    this.tools = tools;
    this.mockFlag = mockFlag;
    this.sessionAdapter = sessionAdapter;
  }

  public ModelAdapter sessionAdapter() {
    return sessionAdapter;
  }

  public ModelAdapter adapterFor(ModelRole role) {
    RoleModelConfig overlay = sessionConfig.roles().of(role);
    if (!overlay.configured()) return sessionAdapter;
    return cache.computeIfAbsent(role, ignored -> ModelAdapterFactory.create(resolve(overlay), tools, mockFlag));
  }

  /** 探索子循环使用的适配器。配置了独立模型时带会话模型回退。 */
  public synchronized ModelAdapter exploreAdapter() {
    if (exploreAdapter == null) {
      ModelAdapter primary = adapterFor(ModelRole.EXPLORE);
      exploreAdapter = primary == sessionAdapter || sessionAdapter == null
          ? primary : new FallbackModelAdapter(primary, sessionAdapter);
    }
    return exploreAdapter;
  }

  public String displayName(ModelRole role) {
    RoleModelConfig overlay = sessionConfig.roles().of(role);
    if (overlay.model() != null) return overlay.model();
    return sessionConfig.model();
  }

  public RuntimeConfig resolve(RoleModelConfig overlay) {
    RuntimeConfig resolved = sessionConfig;
    if (overlay.model() != null) resolved = resolved.withModel(overlay.model());
    if (overlay.baseUrl() != null) resolved = resolved.withBaseUrl(overlay.baseUrl());
    if (overlay.authToken() != null) resolved = resolved.withAuthToken(overlay.authToken());
    if (overlay.protocol() != null) resolved = resolved.withProtocol(overlay.protocol());
    return resolved;
  }

  public String rolesSummary() {
    StringBuilder text = new StringBuilder();
    for (ModelRole role : ModelRole.values()) {
      if (!text.isEmpty()) text.append('\n');
      text.append(role.label()).append("：").append(displayName(role));
    }
    return text.toString();
  }
}
