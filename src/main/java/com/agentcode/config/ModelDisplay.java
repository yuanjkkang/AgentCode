package com.agentcode.config;

/**
 * 界面上的当前模型显示名。
 *
 * <p>走 Mock 时显示 {@code mock}，避免把配置里另一个模型名当成正在使用的模型。
 */
public final class ModelDisplay {
  private ModelDisplay() {
  }

  /**
   * {@code mockFlag} 为启动参数 {@code --mock}。模型名本身是 mock 时同样显示 mock。
   */
  public static String modelName(RuntimeConfig config, boolean mockFlag) {
    if (mockFlag) return "mock";
    if (config == null) return "unknown";
    if (config.protocol() == ModelProtocol.MOCK) return "mock";
    if (config.model() == null || config.model().isBlank()) return "unknown";
    if ("mock".equalsIgnoreCase(config.model())) return "mock";
    return config.model();
  }

  /** 走 Mock 时协议也显示 mock，避免界面仍写着另一套协议。 */
  public static String protocolName(RuntimeConfig config, boolean mockFlag) {
    if (mockFlag) return "mock";
    if (config == null || config.protocol() == null) return ModelProtocol.ANTHROPIC.protocolValue();
    if (config.protocol() == ModelProtocol.MOCK || "mock".equalsIgnoreCase(config.model())) return "mock";
    return config.protocol().protocolValue();
  }
}
