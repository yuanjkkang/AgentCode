package com.agentcode.fs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 把路径解析成可比较的规范形式，包含符号链接和 macOS {@code /var} 别名。
 *
 * <p>权限检查和 Git worktree 比较必须使用本方法。尚不存在的路径会先解析最近的
 * 已存在祖先，再拼回缺失后缀，这样新文件仍能和真实父目录比较为同一位置。
 */
public final class CanonicalPath {
  private CanonicalPath() {
  }

  public static Path resolve(Path path) {
    if (path == null) {
      throw new IllegalArgumentException("path is required");
    }
    Path absolute = path.toAbsolutePath().normalize();
    try {
      Path current = absolute;
      List<String> missingNames = new ArrayList<>();
      // 向上找到已存在的祖先，再用 toRealPath() 解析。
      while (current != null && !Files.exists(current)) {
        Path fileName = current.getFileName();
        if (fileName == null) break;
        missingNames.add(fileName.toString());
        current = current.getParent();
      }
      if (current != null && Files.exists(current)) {
        Path resolved = current.toRealPath();
        for (int i = missingNames.size() - 1; i >= 0; i--) {
          resolved = resolved.resolve(missingNames.get(i));
        }
        return resolved.normalize();
      }
    } catch (Exception ignored) {
      // 真实路径无法解析时，退回绝对路径规范化。
    }
    return absolute;
  }
}
