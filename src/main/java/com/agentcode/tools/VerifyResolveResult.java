package com.agentcode.tools;

/** 一次命令推断的结果。非 UNIQUE 时 {@code command} 为空。 */
public record VerifyResolveResult(VerifyResolveStatus status, VerifyCommand command) {
  public static VerifyResolveResult unique(VerifyCommand command) {
    return new VerifyResolveResult(VerifyResolveStatus.UNIQUE, command);
  }

  public static VerifyResolveResult ambiguous() {
    return new VerifyResolveResult(VerifyResolveStatus.AMBIGUOUS, null);
  }

  public static VerifyResolveResult none() {
    return new VerifyResolveResult(VerifyResolveStatus.NONE, null);
  }
}
