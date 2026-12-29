package com.agentcode.context;

import com.agentcode.core.ChatMessage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class MicroCompactService {
  public static final String CLEAR_MARKER = "[Output cleared for context space]";
  private static final double MICROCOMPACT_UTILIZATION = 0.50;
  private static final int KEEP_RECENT_TOOL_RESULTS = 3;
  private static final Set<String> COMPACTABLE_TOOLS = Set.of(
      "read_file",
      "grep_files",
      "find_definition",
      "find_references",
      "find_implementations",
      "glob_files",
      "list_files",
      "run_command",
      "web_fetch");

  private MicroCompactService() {
  }

  public static List<ChatMessage> microcompact(List<ChatMessage> messages, int contextWindow) {
    List<ChatMessage> sanitized = dropAttachmentsOnClearedResults(messages);
    ContextStats stats = TokenEstimator.compute(sanitized, contextWindow);
    double utilization = contextWindow <= 0 ? 0 : (double) stats.estimatedTokens() / contextWindow;
    if (utilization < MICROCOMPACT_UTILIZATION) {
      return sanitized;
    }

    List<Integer> toolResultIndices = new ArrayList<>();
    for (int i = 0; i < sanitized.size(); i++) {
      ChatMessage message = sanitized.get(i);
      if (message instanceof ChatMessage.ToolResultMessage result && COMPACTABLE_TOOLS.contains(result.toolName())) {
        toolResultIndices.add(i);
      }
    }

    if (toolResultIndices.size() <= KEEP_RECENT_TOOL_RESULTS) {
      return sanitized;
    }

    Set<Integer> clearIndices = new HashSet<>(
        toolResultIndices.subList(0, toolResultIndices.size() - KEEP_RECENT_TOOL_RESULTS));
    List<ChatMessage> compacted = new ArrayList<>(sanitized.size());
    boolean changed = sanitized != messages;
    for (int i = 0; i < sanitized.size(); i++) {
      ChatMessage message = sanitized.get(i);
      if (clearIndices.contains(i) && message instanceof ChatMessage.ToolResultMessage result) {
        if (!CLEAR_MARKER.equals(result.content()) || !result.attachments().isEmpty()) {
          changed = true;
          // 正文清掉后不再保留图片附件，避免后续请求继续把旧图送给模型。
          compacted.add(new ChatMessage.ToolResultMessage(
              result.toolUseId(), result.toolName(), CLEAR_MARKER, result.isError()));
        } else {
          compacted.add(message);
        }
      } else {
        compacted.add(message);
      }
    }
    return changed ? compacted : sanitized;
  }

  /** 已经清掉正文的结果不得继续携带图片附件，即使当前上下文还没到压缩阈值。 */
  private static List<ChatMessage> dropAttachmentsOnClearedResults(List<ChatMessage> messages) {
    boolean changed = false;
    List<ChatMessage> sanitized = new ArrayList<>(messages.size());
    for (ChatMessage message : messages) {
      if (message instanceof ChatMessage.ToolResultMessage result
          && CLEAR_MARKER.equals(result.content())
          && !result.attachments().isEmpty()) {
        changed = true;
        sanitized.add(new ChatMessage.ToolResultMessage(
            result.toolUseId(), result.toolName(), CLEAR_MARKER, result.isError()));
      } else {
        sanitized.add(message);
      }
    }
    return changed ? sanitized : messages;
  }
}
