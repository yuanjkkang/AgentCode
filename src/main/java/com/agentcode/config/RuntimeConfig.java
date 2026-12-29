package com.agentcode.config;

import com.agentcode.model.RoleModelSettings;
import java.nio.file.Path;

public record RuntimeConfig(
    String model,
    String baseUrl,
    String authToken,
    int maxOutputTokens,
    int maxRetries,
    int modelTimeoutSeconds,
    int contextWindow,
    boolean stripThinking,
    ModelProtocol protocol,
    boolean openaiSupportsImages,
    RoleModelSettings roles,
    ReasoningEffort reasoningEffort
) {
  public static final RuntimeConfig DEFAULTS = new RuntimeConfig(
      "mock", "", "", 16384, 4, 600, 200_000, false, ModelProtocol.ANTHROPIC, false);

  public RuntimeConfig {
    if (protocol == null) protocol = ModelProtocol.ANTHROPIC;
    if (roles == null) roles = RoleModelSettings.NONE;
  }

  /** 兼容旧的 11 字段构造。推理强度视为未设置。 */
  public RuntimeConfig(String model, String baseUrl, String authToken, int maxOutputTokens, int maxRetries,
      int modelTimeoutSeconds, int contextWindow, boolean stripThinking, ModelProtocol protocol,
      boolean openaiSupportsImages, RoleModelSettings roles) {
    this(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow,
        stripThinking, protocol, openaiSupportsImages, roles, null);
  }

  /** 内部空值表示未设置，以便合并时区分显式的 default。 */
  @Override
  public ReasoningEffort reasoningEffort() {
    return reasoningEffort == null ? ReasoningEffort.DEFAULT : reasoningEffort;
  }

  public boolean hasReasoningEffort() {
    return reasoningEffort != null;
  }

  public RuntimeConfig withReasoningEffort(ReasoningEffort effort) {
    return effort == null ? this : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries,
        modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles, effort);
  }

  /** 兼容旧的 10 字段构造。未写角色时全部回退会话模型。 */
  public RuntimeConfig(
      String model,
      String baseUrl,
      String authToken,
      int maxOutputTokens,
      int maxRetries,
      int modelTimeoutSeconds,
      int contextWindow,
      boolean stripThinking,
      ModelProtocol protocol,
      boolean openaiSupportsImages
  ) {
    this(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow,
        stripThinking, protocol, openaiSupportsImages, RoleModelSettings.NONE);
  }

  /** 兼容旧的 8 字段构造。未写协议时保持 Anthropic 兼容。 */
  public RuntimeConfig(
      String model,
      String baseUrl,
      String authToken,
      int maxOutputTokens,
      int maxRetries,
      int modelTimeoutSeconds,
      int contextWindow,
      boolean stripThinking
  ) {
    this(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow,
        stripThinking, ModelProtocol.ANTHROPIC, false);
  }

  public RuntimeConfig withModel(String model) {
    return model == null || model.isBlank() ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withBaseUrl(String baseUrl) {
    return baseUrl == null || baseUrl.isBlank() ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withAuthToken(String authToken) {
    return authToken == null || authToken.isBlank() ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withMaxOutputTokens(int maxOutputTokens) {
    return maxOutputTokens <= 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withMaxRetries(int maxRetries) {
    return maxRetries < 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withModelTimeoutSeconds(int modelTimeoutSeconds) {
    return modelTimeoutSeconds <= 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withContextWindow(int contextWindow) {
    return contextWindow <= 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withStripThinking(boolean stripThinking) {
    return copy(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withProtocol(ModelProtocol protocol) {
    return protocol == null ? this : copy(model, baseUrl, authToken, maxOutputTokens, maxRetries,
        modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withOpenaiSupportsImages(boolean openaiSupportsImages) {
    return copy(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages, roles);
  }

  public RuntimeConfig withRoles(RoleModelSettings roles) {
    return copy(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages,
        roles == null ? RoleModelSettings.NONE : roles);
  }

  /** 用另一份配置覆盖当前配置：{@code overlay} 中非空且非默认的字段优先。 */
  public RuntimeConfig merge(RuntimeConfig overlay) {
    if (overlay == null) return this;
    return this
        .withModel(overlay.model)
        .withBaseUrl(overlay.baseUrl)
        .withAuthToken(overlay.authToken)
        .withMaxOutputTokens(overlay.maxOutputTokens)
        .withMaxRetries(overlay.maxRetries)
        .withModelTimeoutSeconds(overlay.modelTimeoutSeconds)
        .withContextWindow(overlay.contextWindow)
        .withStripThinking(overlay.stripThinking)
        .withProtocol(overlay.protocol)
        .withOpenaiSupportsImages(overlay.openaiSupportsImages)
        .withRoles(this.roles.merge(overlay.roles))
        .withReasoningEffort(overlay.reasoningEffort);
  }

  public static Path homeDir() {
    String propertyOverride = System.getProperty("agentcode.home");
    if (propertyOverride != null && !propertyOverride.isBlank()) {
      return Path.of(propertyOverride);
    }
    String override = System.getenv("AGENTCODE_HOME");
    if (override != null && !override.isBlank()) {
      return Path.of(override);
    }
    return Path.of(System.getProperty("user.home"), ".agentcode");
  }

  /** 解析项目级配置目录，用于分层配置。 */
  public static Path projectDir(Path cwd) {
    return cwd.resolve(".agentcode");
  }

  private RuntimeConfig copy(
      String model,
      String baseUrl,
      String authToken,
      int maxOutputTokens,
      int maxRetries,
      int modelTimeoutSeconds,
      int contextWindow,
      boolean stripThinking,
      ModelProtocol protocol,
      boolean openaiSupportsImages,
      RoleModelSettings roles
  ) {
    return new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages, roles, reasoningEffort);
  }
}
