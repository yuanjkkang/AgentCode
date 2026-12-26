package com.agentcode.tool;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * 一次工具结果里的图片附件。
 *
 * <p>{@code bytes} 只在本轮请求期间使用。会话持久化只保存路径、类型和大小。
 */
public record MediaAttachment(String path, String mediaType, long size, @JsonIgnore byte[] bytes) {
  public MediaAttachment {
    path = path == null ? "" : path;
    mediaType = mediaType == null ? "" : mediaType;
  }

  public MediaAttachment metadataOnly() {
    return new MediaAttachment(path, mediaType, size, null);
  }
}
