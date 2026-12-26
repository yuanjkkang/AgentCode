package com.agentcode.cli;

import com.agentcode.mode.AgentMode;

/**
 * 解析无头启动参数，并判定是否因用法错误退出。
 *
 * <p>本类型不读取真实标准输入，也不装配运行时。调用方负责提供是否连着终端，
 * 以及已经读到的管道文本。
 */
final class HeadlessLaunch {
  private HeadlessLaunch() {
  }

  record Request(
      boolean printRequested,
      String printTask,
      String positionalTask,
      boolean tui,
      boolean web,
      boolean chooseFolder,
      String modeOverride,
      String outputFormat,
      boolean stdinIsTerminal,
      String stdinText
  ) {
  }

  record Parsed(
      boolean headless,
      String task,
      AgentMode mode,
      OutputFormat outputFormat,
      int usageExitCode,
      String errorMessage
  ) {
    static Parsed interactive() {
      return new Parsed(false, "", null, OutputFormat.TEXT, 0, "");
    }

    static Parsed usage(String message) {
      return new Parsed(true, "", null, OutputFormat.TEXT, 2, message);
    }
  }

  enum OutputFormat {
    TEXT,
    JSON;

    static OutputFormat fromWire(String raw) {
      if (raw == null || raw.isBlank()) return TEXT;
      return switch (raw.trim().toLowerCase()) {
        case "text" -> TEXT;
        case "json" -> JSON;
        default -> null;
      };
    }
  }

  static Parsed parse(Request request) {
    if (request == null) return Parsed.usage("缺少启动参数");
    if (!request.printRequested()) {
      if (notBlank(request.positionalTask())) {
        return Parsed.usage("位置参数只能和 -p 一起使用");
      }
      if (notBlank(request.outputFormat())) {
        return Parsed.usage("--output-format 只能和 -p 一起使用");
      }
      AgentMode interactiveMode = parseMode(request.modeOverride());
      if (request.modeOverride() != null && !request.modeOverride().isBlank() && interactiveMode == null) {
        return new Parsed(false, "", null, OutputFormat.TEXT, 2, "无法识别的 --mode");
      }
      return new Parsed(false, "", interactiveMode, OutputFormat.TEXT, 0, "");
    }
    if (request.tui() || request.web() || request.chooseFolder()) {
      return Parsed.usage("-p 不能和 --tui、--web 或 --choose-folder 一起使用");
    }
    OutputFormat format = OutputFormat.fromWire(request.outputFormat());
    if (format == null) {
      return Parsed.usage("无法识别的 --output-format");
    }
    AgentMode mode = parseMode(request.modeOverride());
    if (request.modeOverride() != null && !request.modeOverride().isBlank() && mode == null) {
      return Parsed.usage("无法识别的 --mode");
    }
    String task = firstNonBlank(request.printTask(), request.positionalTask());
    if (task.isBlank()) {
      if (request.stdinIsTerminal()) {
        return Parsed.usage("缺少任务。请写成 -p \"任务\"，或通过管道提供任务文本。");
      }
      task = request.stdinText() == null ? "" : request.stdinText().trim();
    }
    if (task.isBlank()) {
      return Parsed.usage("缺少任务。请写成 -p \"任务\"，或通过管道提供任务文本。");
    }
    return new Parsed(true, task, mode, format, 0, "");
  }

  private static AgentMode parseMode(String raw) {
    if (raw == null || raw.isBlank()) return null;
    return AgentMode.fromCommandName(raw);
  }

  private static String firstNonBlank(String first, String second) {
    if (notBlank(first)) return first.trim();
    if (notBlank(second)) return second.trim();
    return "";
  }

  private static boolean notBlank(String value) {
    return value != null && !value.isBlank();
  }
}
