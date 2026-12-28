package com.agentcode.delivery;

/** 本轮用户要走的路径。只活在当前轮和交付控制器里，不是会话模式。 */
public enum DeliveryPath {
  DAILY,
  ASK_PATH,
  ENTER,
  CONTINUE,
  EXIT
}
