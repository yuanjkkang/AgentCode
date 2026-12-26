package com.agentcode.mcp;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;

/** 解析 {@code mcp serve} 的工作目录。目录无效时启动失败，不进入等待。 */
public final class McpServeLaunch {
  private McpServeLaunch() {
  }

  public static Path resolveWorkingDirectory(String serveCwd, String parentCwd) {
    Path chosen;
    if (serveCwd != null && !serveCwd.isBlank()) {
      chosen = Path.of(serveCwd);
    } else if (parentCwd != null && !parentCwd.isBlank()) {
      chosen = Path.of(parentCwd);
    } else {
      chosen = Path.of("").toAbsolutePath();
    }
    Path resolved = CanonicalPath.resolve(chosen);
    if (!Files.isDirectory(resolved)) {
      throw new IllegalArgumentException("mcp serve 目录不存在或不是目录：" + resolved);
    }
    return resolved;
  }
}
