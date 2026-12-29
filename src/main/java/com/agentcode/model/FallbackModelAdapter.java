package com.agentcode.model;

import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.tool.ToolDefinition;
import java.util.List;

/** 主模型调用失败时改用备用模型重试一次。备用模型再失败则抛出。 */
public final class FallbackModelAdapter implements ModelAdapter {
  public static final String NOTICE = "探索模型调用失败，改用当前会话模型重试一次。";

  private final ModelAdapter primary;
  private final ModelAdapter fallback;

  public FallbackModelAdapter(ModelAdapter primary, ModelAdapter fallback) {
    this.primary = primary;
    this.fallback = fallback;
  }

  private interface Call {
    AgentStep on(ModelAdapter adapter) throws Exception;
  }

  private AgentStep attempt(AgentLoopListener listener, Call call) throws Exception {
    try {
      return call.on(primary);
    } catch (InterruptedException interrupted) {
      throw interrupted;
    } catch (Exception error) {
      if (listener != null) listener.onModelNotice(NOTICE);
      return call.on(fallback);
    }
  }

  @Override
  public AgentStep next(List<ChatMessage> messages) throws Exception {
    return attempt(null, adapter -> adapter.next(messages));
  }

  @Override
  public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) throws Exception {
    return attempt(listener, adapter -> adapter.next(messages, listener));
  }

  @Override
  public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
      List<ToolDefinition> visibleTools) throws Exception {
    return attempt(listener, adapter -> adapter.next(messages, listener, visibleTools));
  }

  @Override
  public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
      List<ToolDefinition> visibleTools, ModelCallOptions options) throws Exception {
    return attempt(listener, adapter -> adapter.next(messages, listener, visibleTools, options));
  }

  @Override
  public boolean supportsImages() {
    return primary.supportsImages() && fallback.supportsImages();
  }
}
