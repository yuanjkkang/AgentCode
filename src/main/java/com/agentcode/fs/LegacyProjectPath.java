package com.agentcode.fs;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 目录已改名为 {@code .agentcode} 后，把旧会话里残留的 {@code .codeauto} 路径映射到新目录。
 *
 * <p>旧目录仍在时不映射，避免把停用路径重新接回运行时。
 */
public final class LegacyProjectPath {
  private LegacyProjectPath() {
  }

  /** 在需要时改写相对路径或工作区内的绝对路径；否则原样返回。 */
  public static String rewrite(Path cwd, String rawPath) {
    if (cwd == null || rawPath == null || rawPath.isBlank()) return rawPath;
    Path root = cwd.toAbsolutePath().normalize();
    if (Files.isDirectory(root.resolve(".codeauto")) || !Files.isDirectory(root.resolve(".agentcode"))) {
      return rawPath;
    }
    String normalized = rawPath.replace('\\', '/');
    if (normalized.equals(".codeauto") || normalized.startsWith(".codeauto/")) {
      return ".agentcode" + normalized.substring(".codeauto".length());
    }
    try {
      Path candidate = Path.of(rawPath);
      if (!candidate.isAbsolute()) return rawPath;
      Path absolute = candidate.normalize();
      Path oldRoot = root.resolve(".codeauto");
      if (absolute.startsWith(oldRoot)) {
        return root.resolve(".agentcode").resolve(oldRoot.relativize(absolute)).toString();
      }
    } catch (Exception ignored) {
      return rawPath;
    }
    return rawPath;
  }
}
