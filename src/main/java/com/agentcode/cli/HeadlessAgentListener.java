package com.agentcode.cli;

import com.agentcode.core.AgentLoopListener;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.VerificationOutcome;
import java.io.PrintStream;

/** 无头观察者：进度写到标准错误，不把流式正文打到标准输出。 */
final class HeadlessAgentListener implements AgentLoopListener {
  private final PrintStream err;

  HeadlessAgentListener(PrintStream err) {
    this.err = err == null ? System.err : err;
  }

  @Override
  public void onProgressMessage(String content) {
    if (content != null && !content.isBlank()) {
      err.println("[progress] " + content);
    }
  }

  @Override
  public void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {
    err.println("[activity] " + (elapsedMillis / 1000) + "s tools=" + toolCalls
        + " " + ConsoleAgentListener.activityLabel(phase, detail));
  }

  @Override
  public void onToolStart(String toolName, com.fasterxml.jackson.databind.JsonNode input) {
    err.println("[tool] " + toolName + " started");
  }

  @Override
  public void onToolResult(String toolName, String output, boolean isError) {
    String status = isError ? "failed" : "completed";
    int chars = output == null ? 0 : output.length();
    err.println("[tool] " + toolName + " " + status + " (" + chars + " chars)");
    // 失败原因写到标准错误，无头用户不用等最终回答也能看到钩子拒绝。
    if (isError && output != null && !output.isBlank()) {
      err.println(output);
    }
  }

  @Override
  public void onVerifyStart(String command) {
    err.println("[verify] 正在验证：" + (command == null ? "" : command));
  }

  @Override
  public void onVerifyResult(VerificationOutcome outcome) {
    if (outcome == null) return;
    err.println(outcome.display());
  }

  @Override
  public void onTestResult(TestRunResult result) {
    if (result == null) return;
    err.println(result.displayLine());
    if (!result.passed() && result.summary() != null && !result.summary().isBlank()
        && !"测试失败".equals(result.summary())) {
      err.println(result.summary());
    }
  }
}
