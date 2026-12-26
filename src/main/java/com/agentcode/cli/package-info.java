/**
 * 行式 CLI 适配层。
 *
 * <p>{@link com.agentcode.cli.AgentCodeCli} 只解析参数，并分流到 CLI、TUI、Web 或无头任务。
 * 会话状态、斜杠命令执行、运行时装配和控制台输出由本包其他类型负责。
 * 循环规则留在 {@code com.agentcode.core}。
 */
package com.agentcode.cli;
