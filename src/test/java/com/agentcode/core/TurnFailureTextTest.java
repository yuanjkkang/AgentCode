package com.agentcode.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TurnFailureTextTest {
  @Test
  void authFailureAsksToCheckKeyAddressAndProtocol() {
    TurnFailureText text = TurnFailureText.from(
        new IllegalStateException("模型请求失败：HTTP 401 unauthorized"),
        "secret-token-value");

    assertTrue(text.reason().contains("401"));
    assertTrue(text.nextStep().contains("密钥"));
    assertTrue(text.nextStep().contains("地址"));
    assertTrue(text.nextStep().contains("协议"));
    assertFalse(text.reason().contains("secret-token-value"));
    assertFalse(text.display().contains("secret-token-value"));
  }

  @Test
  void timeoutAsksToCheckAddressAndNetwork() {
    TurnFailureText text = TurnFailureText.from(
        new IllegalStateException("模型连接失败：timed out"),
        null);

    assertTrue(text.nextStep().contains("地址"));
    assertTrue(text.nextStep().contains("网络"));
  }

  @Test
  void redactsConfiguredTokenFromReason() {
    TurnFailureText text = TurnFailureText.from(
        new IllegalStateException("upstream rejected token secret-token-value"),
        "secret-token-value");

    assertFalse(text.reason().contains("secret-token-value"));
    assertTrue(text.reason().contains("已隐藏"));
  }
}
