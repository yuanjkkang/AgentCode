package com.agentcode.fs;

/** 无交互时的缺省敏感读取提示：拒绝本次读取。 */
public final class RejectingSecretReadPrompt implements SecretReadPrompt {
  public static final RejectingSecretReadPrompt INSTANCE = new RejectingSecretReadPrompt();

  private RejectingSecretReadPrompt() {
  }

  @Override
  public SecretReadDecision confirm(SecretReadRequest request) {
    return SecretReadDecision.deny();
  }
}
