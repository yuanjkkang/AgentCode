package com.agentcode.command;

import com.agentcode.config.ReasoningEffort;
import com.agentcode.config.RuntimeConfig;

/** CLI 与 TUI 共用的推理强度命令。保存和重建循环由界面完成。 */
public final class EffortCommands {
  private EffortCommands() {
  }

  public record Result(boolean handled, String message, RuntimeConfig updatedConfig) {
  }

  public static boolean isEffortCommand(String input) {
    return input != null && (input.equals("/effort") || input.startsWith("/effort "));
  }

  public static Result handle(String input, RuntimeConfig current) {
    RuntimeConfig config = current == null ? RuntimeConfig.DEFAULTS : current;
    if (!isEffortCommand(input)) return new Result(false, "", null);
    String value = input.substring("/effort".length()).trim();
    if (value.isEmpty()) {
      return new Result(true, "当前推理强度：" + config.reasoningEffort().protocolValue()
          + "。用法：/effort " + ReasoningEffort.CHOICES, null);
    }
    try {
      ReasoningEffort effort = ReasoningEffort.fromProtocolValue(value);
      return new Result(true, "推理强度已切换为 " + effort.protocolValue(), config.withReasoningEffort(effort));
    } catch (IllegalArgumentException error) {
      return new Result(true, error.getMessage(), null);
    }
  }
}
