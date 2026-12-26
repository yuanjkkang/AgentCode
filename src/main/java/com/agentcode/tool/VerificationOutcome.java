package com.agentcode.tool;

/**
 * 一次改后验证的结构化结论。三端展示同一份 {@link #display()}。
 */
public record VerificationOutcome(
    VerificationStatus status,
    String command,
    String summary,
    String reason,
    String nextStep
) {
  public VerificationOutcome {
    command = command == null ? "" : command;
    summary = summary == null ? "" : summary;
    reason = reason == null ? "" : reason;
    nextStep = nextStep == null ? "" : nextStep;
  }

  public static VerificationOutcome passed(String command) {
    return new VerificationOutcome(VerificationStatus.PASSED, command, "验证通过", "", "继续当前会话");
  }

  public static VerificationOutcome failed(String command, String summary) {
    return new VerificationOutcome(
        VerificationStatus.FAILED,
        command,
        summary == null || summary.isBlank() ? "测试失败" : summary,
        "改后验证失败",
        "先看失败摘要，再改相关文件。也可以恢复本轮开始前的检查点。");
  }

  public static VerificationOutcome skipped(String command, String reason, String nextStep) {
    return new VerificationOutcome(VerificationStatus.SKIPPED, command, "", reason, nextStep);
  }

  /** 三端共用的结论行。 */
  public String display() {
    return switch (status) {
      case PASSED -> "验证通过" + (command.isBlank() ? "" : "：" + command);
      case FAILED -> {
        String text = "验证失败";
        if (!command.isBlank()) text += "：" + command;
        if (!summary.isBlank()) text += "\n" + summary;
        if (!nextStep.isBlank()) text += "\n" + nextStep;
        yield text;
      }
      case SKIPPED -> {
        String text = "未验证";
        if (!reason.isBlank()) text += "：" + reason;
        if (!nextStep.isBlank()) text += "\n下一步：" + nextStep;
        yield text;
      }
    };
  }
}
