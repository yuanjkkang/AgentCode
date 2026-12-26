package com.agentcode.command;

import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeChangeResult;
import com.agentcode.mode.ModeController;

/**
 * CLI 与 TUI 共用的模式命令处理。界面只展示返回文本，不自行判断切换规则。
 */
public final class ModeCommands {
  private ModeCommands() {
  }

  public static String describe(ModeController mode) {
    StringBuilder text = new StringBuilder();
    text.append("当前模式：").append(mode.current().label()).append('\n');
    for (AgentMode item : AgentMode.values()) {
      text.append(item == mode.current() ? "* " : "  ");
      text.append(item.label()).append("  /mode ").append(item.commandName()).append('\n');
    }
    text.append("也可用 /plan 进入计划，确认界面关闭后用 /act 离开计划。");
    return text.toString();
  }

  public static String firstHint(ModeController mode) {
    return "当前模式是" + mode.current().label()
        + "。可用 /mode 查看五种模式，或用 /mode plan、/mode readonly、/mode ask、/mode edit、/mode ask-all 切换。";
  }

  public static String handle(String input, ModeController mode) {
    if (mode == null) return "当前会话没有模式控制器。";
    if ("/mode".equals(input)) return describe(mode);
    if (input.startsWith("/mode ")) {
      AgentMode next = AgentMode.fromCommandName(input.substring("/mode ".length()));
      if (next == null) {
        return "无法识别的模式。可用：plan、readonly、ask、edit、ask-all。";
      }
      return format(mode.switchIdle(next));
    }
    if ("/plan".equals(input)) return format(mode.switchIdle(AgentMode.PLAN));
    if ("/act".equals(input)) return format(mode.leavePlan());
    return null;
  }

  public static boolean isModeCommand(String input) {
    return input != null && (input.equals("/mode") || input.startsWith("/mode ")
        || input.equals("/plan") || input.equals("/act"));
  }

  private static String format(ModeChangeResult result) {
    return result.message();
  }
}
