package com.agentcode.cli;

import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.fs.SecretReadRequest;

/** 无头敏感读取：一律拒绝，并把原因和下一步记入本轮报告。 */
final class DenyingSecretReadPrompt implements SecretReadPrompt {
  private final TurnReport report;

  DenyingSecretReadPrompt(TurnReport report) {
    this.report = report;
  }

  @Override
  public SecretReadDecision confirm(SecretReadRequest request) {
    if (report != null) {
      report.recordDenial("读取敏感文件", "无头任务不能确认本次敏感读取。",
          "可回到交互界面确认，或改读不含认证信息的文件。");
    }
    return SecretReadDecision.deny();
  }
}
