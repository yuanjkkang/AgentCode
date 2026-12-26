package com.agentcode.tools;

import com.agentcode.core.ChatMessage;
import com.agentcode.tool.MediaAttachment;
import com.agentcode.tool.ToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 在下一次模型请求前，按路径重新读取仍被允许的图片。
 *
 * <p>解析失败时把对应工具结果改成明确错误，不补二进制。循环本身不读文件。
 */
public final class MediaAttachmentResolver implements com.agentcode.tool.MediaAttachmentResolver {
  @Override
  public List<ChatMessage> resolve(List<ChatMessage> messages, ToolContext context) {
    if (messages == null || messages.isEmpty()) return messages == null ? List.of() : messages;
    List<ChatMessage> resolved = new ArrayList<>(messages.size());
    for (ChatMessage message : messages) {
      if (message instanceof ChatMessage.ToolResultMessage result && !result.attachments().isEmpty()) {
        resolved.add(resolveResult(result, context));
      } else {
        resolved.add(message);
      }
    }
    return resolved;
  }

  private static ChatMessage.ToolResultMessage resolveResult(
      ChatMessage.ToolResultMessage result,
      ToolContext context
  ) {
    if (context == null || !context.supportsImages()) {
      return new ChatMessage.ToolResultMessage(
          result.toolUseId(), result.toolName(), "当前模型不能看图", true, List.of());
    }
    List<MediaAttachment> loaded = new ArrayList<>();
    for (MediaAttachment attachment : result.attachments()) {
      MediaAttachment next = load(attachment, context);
      if (next == null) {
        return new ChatMessage.ToolResultMessage(
            result.toolUseId(),
            result.toolName(),
            "图片附件无法读取：" + attachment.path(),
            true,
            List.of());
      }
      loaded.add(next);
    }
    return new ChatMessage.ToolResultMessage(
        result.toolUseId(), result.toolName(), result.content(), result.isError(), loaded);
  }

  private static MediaAttachment load(MediaAttachment attachment, ToolContext context) {
    try {
      WorkspaceFileAccess.ResolvedPath resolved = WorkspaceFileAccess.resolveReadable(context, attachment.path());
      if (!resolved.ok()) return null;
      Path file = resolved.path();
      if (!Files.isRegularFile(file)) return null;
      long size = Files.size(file);
      if (size > WorkspaceFileAccess.MAX_FILE_BYTES) return null;
      if (MediaKind.fromFileName(file.getFileName() == null ? attachment.path() : file.getFileName().toString())
          != MediaKind.IMAGE) {
        return null;
      }
      byte[] bytes = Files.readAllBytes(file);
      String mediaType = attachment.mediaType() == null || attachment.mediaType().isBlank()
          ? MediaKind.imageMediaType(file.getFileName().toString())
          : attachment.mediaType();
      return new MediaAttachment(attachment.path(), mediaType, size, bytes);
    } catch (Exception ignored) {
      return null;
    }
  }
}
