package com.agentcode.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 判断一次 {@code run_command} 是不是产品列出的测试命令。
 *
 * <p>只看第一个可执行文件名，去掉路径后再比较。{@code echo mvn test} 的第一个词是
 * {@code echo}，不算测试。识别不等于批准命令。
 */
public final class TestCommandDetector {
  private TestCommandDetector() {
  }

  public static boolean detect(String command, List<String> args) {
    List<String> parts = flatten(command, args);
    if (parts.isEmpty()) return false;
    String executable = executableName(parts.getFirst());
    List<String> rest = parts.subList(1, parts.size());
    return switch (executable) {
      case "mvn", "mvnw" -> containsAny(rest, "test", "verify");
      case "gradle", "gradlew", "npm", "pnpm", "yarn", "go", "cargo" -> rest.contains("test");
      case "pytest" -> true;
      case "python", "python3" -> isPythonPytest(rest);
      default -> false;
    };
  }

  private static List<String> flatten(String command, List<String> args) {
    List<String> parts = new ArrayList<>();
    if (args != null && !args.isEmpty()) {
      if (command != null && !command.isBlank()) parts.add(command.trim());
      for (String arg : args) {
        if (arg != null) parts.add(arg);
      }
      return parts;
    }
    if (command == null || command.isBlank()) return List.of();
    try {
      return RunCommandTool.splitCommand(command.trim());
    } catch (IllegalArgumentException ignored) {
      return List.of();
    }
  }

  private static String executableName(String executable) {
    String normalized = executable == null ? "" : executable.trim().replace('\\', '/');
    int slash = normalized.lastIndexOf('/');
    String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
    String lower = base.toLowerCase(Locale.ROOT);
    // Windows 包装脚本带后缀，去掉后再和 mvnw / gradlew 比较。
    if (lower.endsWith(".cmd") || lower.endsWith(".bat") || lower.endsWith(".exe")) {
      int dot = lower.lastIndexOf('.');
      return lower.substring(0, dot);
    }
    return lower;
  }

  private static boolean containsAny(List<String> args, String first, String second) {
    return args.contains(first) || args.contains(second);
  }

  private static boolean isPythonPytest(List<String> args) {
    for (int i = 0; i < args.size() - 1; i++) {
      if ("-m".equals(args.get(i)) && "pytest".equals(args.get(i + 1))) return true;
    }
    return false;
  }
}
