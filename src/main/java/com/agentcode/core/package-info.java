/**
 * CLI、TUI、Web 共用的 Agent 运行时类型。
 *
 * <p>{@link com.agentcode.core.AgentLoop} 负责一轮用户请求：压缩、模型调用、
 * 工具批处理、协作式取消，以及可选的 Git 检查点。本包中的消息和监听器类型
 * 是循环与各端之间的契约。
 */
package com.agentcode.core;
