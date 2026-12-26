package com.agentcode.tools;

import java.util.Locale;

/** 读文件时的媒体种类。协议扩展名停在识别边界。 */
public enum MediaKind {
  TEXT, IMAGE, PDF, UNSUPPORTED;

  public static MediaKind fromFileName(String fileName) {
    if (fileName == null || fileName.isBlank()) return TEXT;
    String lower = fileName.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
        || lower.endsWith(".gif") || lower.endsWith(".webp")) {
      return IMAGE;
    }
    if (lower.endsWith(".pdf")) return PDF;
    return TEXT;
  }

  public static String imageMediaType(String fileName) {
    if (fileName == null) return "application/octet-stream";
    String lower = fileName.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".png")) return "image/png";
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
    if (lower.endsWith(".gif")) return "image/gif";
    if (lower.endsWith(".webp")) return "image/webp";
    return "application/octet-stream";
  }
}
