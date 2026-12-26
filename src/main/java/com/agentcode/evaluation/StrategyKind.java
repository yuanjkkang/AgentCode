package com.agentcode.evaluation;

/** 下轮策略种类。界面展示中文说明，提示组装只读取对应要求。 */
public enum StrategyKind {
  CHECK_BEFORE_EDIT,
  NARROW_TASK,
  FAILURE_RECOVERED,
  VERIFY_FAILED,
  VERIFY_RECOVERED
}
