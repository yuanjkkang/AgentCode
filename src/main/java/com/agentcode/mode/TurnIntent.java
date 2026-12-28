package com.agentcode.mode;

/**
 * 本轮用户目标。只活在当前 {@code runTurn}，不写入会话模式。
 */
public enum TurnIntent {
  /** 只要评估、解释或审查，先回答。 */
  ANSWER,
  /** 修改、实现或拿不准时按当前模式动手。 */
  WORK
}
