package com.agentcode.tools;

/** 验证命令推断结果。只有 UNIQUE 才能自动跑。 */
public enum VerifyResolveStatus {
  UNIQUE,
  AMBIGUOUS,
  NONE
}
