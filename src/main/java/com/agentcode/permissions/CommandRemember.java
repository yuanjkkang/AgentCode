package com.agentcode.permissions;

/**
 * 命令合并确认的记住范围。
 *
 * <p>{@link #NONE} 只执行这一次；{@link #TURN} 本轮内同一条命令不再询问；
 * {@link #ALWAYS} 写入持久权限规则，之后同一条命令不再询问。
 */
public enum CommandRemember {
  NONE,
  TURN,
  ALWAYS
}
