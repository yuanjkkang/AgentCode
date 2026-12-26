package com.agentcode.config;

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
    boolean openaiSupportsImages
) {
  public static final RuntimeConfig DEFAULTS = new RuntimeConfig(
      "mock", "", "", 16384, 4, 600, 200_000, false, ModelProtocol.ANTHROPIC, false);

  public RuntimeConfig {
    if (protocol == null) protocol = ModelProtocol.ANTHROPIC;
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
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withBaseUrl(String baseUrl) {
    return baseUrl == null || baseUrl.isBlank() ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withAuthToken(String authToken) {
    return authToken == null || authToken.isBlank() ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withMaxOutputTokens(int maxOutputTokens) {
    return maxOutputTokens <= 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withMaxRetries(int maxRetries) {
    return maxRetries < 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withModelTimeoutSeconds(int modelTimeoutSeconds) {
    return modelTimeoutSeconds <= 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withContextWindow(int contextWindow) {
    return contextWindow <= 0 ? this : copy(model, baseUrl, authToken, maxOutputTokens,
        maxRetries, modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withStripThinking(boolean stripThinking) {
    return copy(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withProtocol(ModelProtocol protocol) {
    return protocol == null ? this : copy(model, baseUrl, authToken, maxOutputTokens, maxRetries,
        modelTimeoutSeconds, contextWindow, stripThinking, protocol, openaiSupportsImages);
  }

  public RuntimeConfig withOpenaiSupportsImages(boolean openaiSupportsImages) {
    return copy(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages);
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
        .withOpenaiSupportsImages(overlay.openaiSupportsImages);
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

  private static RuntimeConfig copy(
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
    return new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds,
        contextWindow, stripThinking, protocol, openaiSupportsImages);
  }
}
