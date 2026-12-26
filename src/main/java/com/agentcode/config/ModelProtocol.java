package com.agentcode.config;

/**
 * 模型协议的封闭取值。配置、环境变量、命令和 Web JSON 都先收成这个枚举。
 *
 * <p>无法识别的值失败关闭，不回退成 Anthropic。缺省或空白视为 Anthropic，以兼容旧配置。
 */
public enum ModelProtocol {
  ANTHROPIC("anthropic"),
  OPENAI("openai"),
  MOCK("mock");

  private final String protocolValue;

  ModelProtocol(String protocolValue) {
    this.protocolValue = protocolValue;
  }

  /** 界面、配置文件和命令使用的小写原文。 */
  public String protocolValue() {
    return protocolValue;
  }

  /**
   * 把边界上的协议原文收成枚举。空白视为 Anthropic；无法识别时抛出明确错误。
   */
  public static ModelProtocol fromProtocolValue(String value) {
    if (value == null || value.isBlank()) return ANTHROPIC;
    String normalized = value.trim().toLowerCase();
    for (ModelProtocol protocol : values()) {
      if (protocol.protocolValue.equals(normalized)) return protocol;
    }
    throw new IllegalArgumentException("无法识别的协议：" + value.trim()
        + "。可用值是 anthropic、openai、mock。");
  }
}
