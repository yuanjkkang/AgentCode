package com.agentcode.tool;

import com.agentcode.core.ChatMessage;
import java.util.List;

/**
 * 在模型请求前解析图片附件。
 *
 * <p>{@code AgentLoop} 只调用本接口，不自己读文件。
 */
public interface MediaAttachmentResolver {
  List<ChatMessage> resolve(List<ChatMessage> messages, ToolContext context);
}
