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
    boolean stripThinking
) {
  public static final RuntimeConfig DEFAULTS = new RuntimeConfig("mock", "", "", 16384, 4, 600, 200_000, false);

  public RuntimeConfig withModel(String model) {
    return model == null || model.isBlank()
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withBaseUrl(String baseUrl) {
    return baseUrl == null || baseUrl.isBlank()
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withAuthToken(String authToken) {
    return authToken == null || authToken.isBlank()
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withMaxOutputTokens(int maxOutputTokens) {
    return maxOutputTokens <= 0
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withMaxRetries(int maxRetries) {
    return maxRetries < 0
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withModelTimeoutSeconds(int modelTimeoutSeconds) {
    return modelTimeoutSeconds <= 0
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withContextWindow(int contextWindow) {
    return contextWindow <= 0
        ? this
        : new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
  }

  public RuntimeConfig withStripThinking(boolean stripThinking) {
    return new RuntimeConfig(model, baseUrl, authToken, maxOutputTokens, maxRetries, modelTimeoutSeconds, contextWindow, stripThinking);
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
        .withStripThinking(overlay.stripThinking);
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
}
