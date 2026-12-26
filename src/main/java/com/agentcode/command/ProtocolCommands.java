package com.agentcode.command;

import com.agentcode.config.ModelProtocol;
import com.agentcode.config.RuntimeConfig;

/**
 * CLI 与 TUI 共用的协议命令解析。界面只负责展示结果，不在这里重建循环。
 */
public final class ProtocolCommands {
  private ProtocolCommands() {
  }

  public record Result(boolean handled, String message, RuntimeConfig updatedConfig) {
  }

  public static boolean isProtocolCommand(String input) {
    return input != null && (input.equals("/protocol") || input.startsWith("/protocol "));
  }

  /** {@code /protocol} 查看当前协议；{@code /protocol anthropic|openai|mock} 返回新配置。 */
  public static Result handle(String input, RuntimeConfig current) {
    RuntimeConfig config = current == null ? RuntimeConfig.DEFAULTS : current;
    if ("/protocol".equals(input)) {
      return new Result(true, config.protocol().protocolValue(), null);
    }
    if (input == null || !input.startsWith("/protocol ")) {
      return new Result(false, "", null);
    }
    String value = input.substring("/protocol ".length()).trim();
    if (value.isBlank()) {
      return new Result(true, "Usage: /protocol anthropic|openai|mock", null);
    }
    try {
      ModelProtocol protocol = ModelProtocol.fromProtocolValue(value);
      RuntimeConfig updated = config.withProtocol(protocol);
      return new Result(true, "Switched protocol to " + protocol.protocolValue(), updated);
    } catch (IllegalArgumentException error) {
      return new Result(true, error.getMessage(), null);
    }
  }
}
