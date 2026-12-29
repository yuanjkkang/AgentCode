package com.agentcode.model;

import com.agentcode.core.AgentStep;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.ChatMessage;
import com.agentcode.tool.ToolDefinition;
import java.util.List;

public interface ModelAdapter {
  AgentStep next(List<ChatMessage> messages) throws Exception;

  default AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) throws Exception {
    return next(messages);
  }

  /**
   * 生产路径必须覆盖本方法，按本次传入的可见工具发请求。
   * 默认实现只回退到两参重载，会丢掉 {@code visibleTools}。
   */
  default AgentStep next(
      List<ChatMessage> messages,
      AgentLoopListener listener,
      List<ToolDefinition> visibleTools
  ) throws Exception {
    return next(messages, listener);
  }

  /** 带请求选项的调用。默认忽略选项，保持旧实现行为。 */
  default AgentStep next(
      List<ChatMessage> messages,
      AgentLoopListener listener,
      List<ToolDefinition> visibleTools,
      ModelCallOptions options
  ) throws Exception {
    return next(messages, listener, visibleTools);
  }

  /** 当前模型本次请求能否接收图片。默认不能看图。 */
  default boolean supportsImages() {
    return false;
  }
}
