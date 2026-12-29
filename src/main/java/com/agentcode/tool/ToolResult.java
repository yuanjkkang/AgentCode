package com.agentcode.tool;

import java.util.List;

/**
 * 一次工具调用的结果。
 * {@code awaitUser} 会结束当前轮，让界面收集用户回复。
 * 图片字节放在 {@code attachments}，不写入 {@code output}。
 */
public record ToolResult(boolean ok, String output, boolean awaitUser, List<MediaAttachment> attachments,
    ToolResultDetails details) {
  public ToolResult {
    attachments = attachments == null ? List.of() : List.copyOf(attachments);
    details = details == null ? ToolResultDetails.NONE : details;
  }

  public ToolResult(boolean ok, String output, boolean awaitUser, List<MediaAttachment> attachments) {
    this(ok, output, awaitUser, attachments, ToolResultDetails.NONE);
  }

  public ToolResult withDetails(ToolResultDetails details) {
    return new ToolResult(ok, output, awaitUser, attachments, details);
  }

  /** 替换文本并保留附带信息。 */
  public ToolResult withOutput(String output) {
    return new ToolResult(ok, output, awaitUser, attachments, details);
  }

  public ToolResult(boolean ok, String output, boolean awaitUser) {
    this(ok, output, awaitUser, List.of());
  }

  public static ToolResult ok(String output) {
    return new ToolResult(true, output, false);
  }

  public static ToolResult ok(String output, List<MediaAttachment> attachments) {
    return new ToolResult(true, output, false, attachments);
  }

  public static ToolResult error(String output) {
    return new ToolResult(false, output, false);
  }

  public static ToolResult awaitUser(String output) {
    return new ToolResult(true, output, true);
  }
}
