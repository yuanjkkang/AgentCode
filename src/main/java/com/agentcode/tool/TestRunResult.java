package com.agentcode.tool;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一次测试命令的结构化结果。界面和 JSON 都读这份记录，不从普通命令输出里反推。
 */
public record TestRunResult(
    String command,
    boolean passed,
    int exitCode,
    String summary
) {
  private static final Pattern MAVEN_FAILURES = Pattern.compile(
      "Tests run:\\s*\\d+,\\s*Failures:\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
  private static final Pattern PYTEST_FAILED = Pattern.compile(
      "(\\d+)\\s+failed", Pattern.CASE_INSENSITIVE);

  public TestRunResult {
    command = command == null ? "" : command;
    summary = summary == null ? "" : summary;
  }

  /** 交互 CLI / TUI 追加的一行结论。能统计用例数时带上数量。 */
  public String displayLine() {
    if (passed) return "测试通过";
    Integer failed = failedCaseCount();
    if (failed != null && failed > 0) return "测试失败：" + failed + " 个用例";
    return "测试失败";
  }

  private Integer failedCaseCount() {
    Matcher maven = MAVEN_FAILURES.matcher(summary);
    if (maven.find()) return Integer.parseInt(maven.group(1));
    Matcher pytest = PYTEST_FAILED.matcher(summary);
    if (pytest.find()) return Integer.parseInt(pytest.group(1));
    return null;
  }
}
