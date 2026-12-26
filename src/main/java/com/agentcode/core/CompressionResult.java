package com.agentcode.core;

import java.util.List;

/** 用上下文摘要替换较早会话消息后的结果。 */
public record CompressionResult(
    List<ChatMessage> messages,
    ChatMessage.ContextSummaryMessage summary,
    int removedCount,
    int tokensBefore,
    int tokensAfter
) {
}
