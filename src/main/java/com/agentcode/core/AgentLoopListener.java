package com.agentcode.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentcode.context.CompactService;
import com.agentcode.context.ContextStats;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.VerificationOutcome;
import java.util.List;

/**
 * 一轮 Agent 执行的观察者。各端实现它来流式输出 token、工具事件、压缩和用量，
 * 循环本身不感知 CLI、TUI 或 Web。
 *
 * <p>调用方不需要回调时，使用安全缺省 {@link #NOOP}。
 */
public interface AgentLoopListener {
  AgentLoopListener NOOP = new AgentLoopListener() {
  };

  default void onContextStats(ContextStats stats) {
  }

  default void onProviderUsage(ProviderUsage usage) {
  }

  default void onAutoCompact(CompactService.CompactResult result) {
  }

  default void onProgressMessage(String content) {
  }

  /** 模型回退等提示。单独成一个回调，子循环据此只转发这一类消息。 */
  default void onModelNotice(String content) {
    onProgressMessage(content);
  }

  /** 检索带回并完整送达模型的上下文所在文件。 */
  default void onContextRead(java.util.List<String> paths) {
  }

  default void onAssistantDelta(String delta) {
  }

  default void onThinkingDelta(String delta) {
  }

  default void onAssistantMessage(String content) {
  }

  default void onToolStart(String toolName, JsonNode input) {
  }

  default void onToolResult(String toolName, String output, boolean isError) {
  }

  default void onTestResult(TestRunResult result) {
  }

  default void onVerifyStart(String command) {
  }

  default void onVerifyResult(VerificationOutcome outcome) {
  }

  default void onExploreStart(String goal) {
    onProgressMessage("只读探索已开始");
  }

  default void onExploreEnd(String summary) {
    if (summary != null && !summary.isBlank()) onProgressMessage(summary);
  }

  /**
   * 本轮进行中的动作。{@code phase} 只取 waiting_model、running_tool、compacting。
   * 旧监听器可以不实现。
   */
  default void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {
  }

  default void onTurnComplete(List<ChatMessage> messages) {
  }

  /** @param turnStartIndex 当前轮新增的第一条消息下标 */
  default void onTurnComplete(List<ChatMessage> allMessages, int turnStartIndex) {
    onTurnComplete(allMessages);
  }
}
