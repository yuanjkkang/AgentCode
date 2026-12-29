package com.agentcode.fs;

import java.nio.file.Path;

/**
 * 把绝对路径、相对路径、{@code ./} 和反斜杠写法收成同一种工作区相对路径。
 *
 * <p>只做路径归一，不读文件内容，也不判断权限。文件不存在时仍可得到相对路径。
 */
public final class WorkspaceRelativePath {
  private WorkspaceRelativePath() {
  }

  /**
   * 返回以 {@code /} 分隔的工作区相对路径。
   * 输入为空、路径非法、落在工作区外或就是工作区根本身时返回空字符串。
   */
  public static String normalize(Path cwd, String rawPath) {
    if (cwd == null || rawPath == null || rawPath.isBlank()) return "";
    try {
      Path root = CanonicalPath.resolve(cwd);
      Path resolved = CanonicalPath.resolve(root.resolve(rawPath.trim().replace('\\', '/')));
      if (!resolved.startsWith(root) || resolved.equals(root)) return "";
      return root.relativize(resolved).toString().replace('\\', '/');
    } catch (RuntimeException invalid) {
      // 回答里抽出的片段可能不是合法路径，按无法归一处理。
      return "";
    }
  }
}
