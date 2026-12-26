/**
 * 交互界面共用的斜杠命令元数据和与界面无关的命令处理。
 *
 * <p>CLI 和 TUI 都提供 {@code /help}、{@code /compact} 这类命令。
 * {@link com.agentcode.command.SlashCommandCatalog} 维护用法和说明，避免两端文案漂移。
 * {@link com.agentcode.command.SlashCommandHandlers} 处理 todo、memory、worktree 这类共用命令，只返回文本。
 * 打印到标准输出或写入会话记录，仍由各端 Adapter 完成。
 *
 * <p>Web 不使用这份目录，浏览器操作走 HTTP 处理。
 */
package com.agentcode.command;
