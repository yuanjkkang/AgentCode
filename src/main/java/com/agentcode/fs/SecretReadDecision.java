package com.agentcode.fs;

/** 用户是否允许这一次读取。缺省拒绝。 */
public record SecretReadDecision(boolean allowed) {
  public static SecretReadDecision allow() {
    return new SecretReadDecision(true);
  }

  public static SecretReadDecision deny() {
    return new SecretReadDecision(false);
  }
}
