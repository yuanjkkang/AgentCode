package com.agentcode.core;

/** 模型提供方报告的单步 token 用量。 */
public record ProviderUsage(int inputTokens, int outputTokens, int totalTokens, String source,
    int cacheReadInputTokens, int cacheCreationInputTokens) {
  public ProviderUsage(int inputTokens, int outputTokens, int totalTokens, String source) {
    this(inputTokens, outputTokens, totalTokens, source, 0, 0);
  }
}
