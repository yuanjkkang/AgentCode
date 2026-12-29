/**
 * CLI 与 TUI 共用的终端文本排版。
 *
 * <p>只做 Markdown 文本到终端文本的转换，包括表格对齐、Mermaid 转写和流式缓冲。
 * 不读写终端，不依赖界面类，也不改写会话中保存的原文。
 */
package com.agentcode.render;
