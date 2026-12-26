package com.agentcode.context;

import com.agentcode.core.ChatMessage;
import com.agentcode.tool.MediaAttachment;
import java.util.List;

public final class TokenEstimator {
  private TokenEstimator() {
  }

  public static ContextStats compute(List<ChatMessage> messages, int contextWindow) {
    int tokens = messages.stream().mapToInt(TokenEstimator::estimateMessage).sum();
    double ratio = contextWindow <= 0 ? 0 : (double) tokens / contextWindow;
    String level = ContextWarningLevel.fromRatio(ratio).wireName();
    return new ContextStats(tokens, messages.size(), level);
  }

  /** 按与消息估算相同的规则估计一段文本的 token 数。 */
  public static int estimateText(String text) {
    if (text == null || text.isEmpty()) return 1;
    // CJK 字符单独计数：每个大约 1 到 3 个 token，估算按 1.5。
    // 非 CJK 文本大约每 4 个字符 1 个 token。
    int cjk = 0;
    int other = 0;
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (Character.isHighSurrogate(ch) && i + 1 < text.length()) {
        int cp = Character.toCodePoint(ch, text.charAt(i + 1));
        i++;
        if (isCJK(cp)) { cjk++; } else { other++; }
      } else if (isCJK(ch)) {
        cjk++;
      } else {
        other++;
      }
    }
    // 粗估：CJK 约 1.5 token/字，ASCII 约 0.25 token/字符
    return Math.max(1, (int) (cjk * 1.5 + other * 0.25) + 4);
  }

  private static int estimateMessage(ChatMessage message) {
    String text = switch (message) {
      case ChatMessage.SystemMessage m -> m.content();
      case ChatMessage.UserMessage m -> m.content();
      case ChatMessage.AssistantMessage m -> m.content();
      case ChatMessage.AssistantRawMessage m -> m.content() == null ? "" : m.content().toString();
      case ChatMessage.AssistantProgressMessage m -> m.content();
      case ChatMessage.ToolResultMessage m -> m.content();
      case ChatMessage.ContextSummaryMessage m -> m.content();
      case ChatMessage.AssistantToolCallMessage m -> m.toolName() + " " + m.input();
    };
    int tokens = estimateText(text);
    if (message instanceof ChatMessage.ToolResultMessage result) {
      for (MediaAttachment attachment : result.attachments()) {
        tokens += estimateAttachment(attachment);
      }
    }
    return tokens;
  }

  /** 没有宽高时按附件大小粗估，并给每张图一个下限，避免压缩过晚触发。 */
  private static int estimateAttachment(MediaAttachment attachment) {
    if (attachment == null) return 0;
    long size = attachment.size();
    if (size <= 0 && attachment.bytes() != null) size = attachment.bytes().length;
    int fromSize = (int) Math.max(1, size / 750);
    return Math.max(256, Math.min(1600, fromSize));
  }

  private static boolean isCJK(int codePoint) {
    return (codePoint >= 0x4E00 && codePoint <= 0x9FFF)   // CJK Unified Ideographs
        || (codePoint >= 0x3400 && codePoint <= 0x4DBF)    // CJK Extension A
        || (codePoint >= 0xF900 && codePoint <= 0xFAFF)    // CJK Compatibility Ideographs
        || (codePoint >= 0x3040 && codePoint <= 0x309F)    // Hiragana
        || (codePoint >= 0x30A0 && codePoint <= 0x30FF)    // Katakana
        || (codePoint >= 0xAC00 && codePoint <= 0xD7AF)    // Hangul Syllables
        || (codePoint >= 0x3000 && codePoint <= 0x303F)    // CJK Symbols/Punctuation
        || (codePoint >= 0xFF00 && codePoint <= 0xFFEF);   // Fullwidth Forms
  }
}
