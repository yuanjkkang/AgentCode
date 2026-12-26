package com.agentcode.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 本会话成功改过的相对路径。给摘要排序用。
 *
 * <p>落盘失败不阻断本轮。新会话和分叉从空列表开始。
 */
public final class SessionEditTracker {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final String sessionId;
  private final Path directory;
  private final Set<String> paths = new LinkedHashSet<>();

  private SessionEditTracker(String sessionId, Path directory, List<String> restored) {
    this.sessionId = sessionId;
    this.directory = directory;
    if (restored != null) {
      for (String path : restored) {
        if (path != null && !path.isBlank()) paths.add(path.replace('\\', '/'));
      }
    }
  }

  public static SessionEditTracker inMemory(String sessionId) {
    return new SessionEditTracker(sessionId, null, List.of());
  }

  public static SessionEditTracker load(Path directory, String sessionId) {
    return new SessionEditTracker(sessionId, directory, read(directory, sessionId));
  }

  public synchronized void record(String relativePath) {
    if (relativePath == null || relativePath.isBlank()) return;
    paths.add(relativePath.replace('\\', '/'));
    save();
  }

  public synchronized List<String> paths() {
    return List.copyOf(paths);
  }

  public synchronized void save() {
    if (directory == null || sessionId == null || sessionId.isBlank()) return;
    try {
      Files.createDirectories(directory);
      Path file = directory.resolve(sessionId + ".edits.json");
      Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(paths()) + "\n");
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (Exception error) {
      System.err.println("[AgentCode] 无法保存会话改动列表：" + error.getMessage());
    }
  }

  private static List<String> read(Path directory, String sessionId) {
    if (directory == null || sessionId == null || sessionId.isBlank()) return List.of();
    Path file = directory.resolve(sessionId + ".edits.json");
    if (!Files.isRegularFile(file)) return List.of();
    try {
      String[] values = MAPPER.readValue(file.toFile(), String[].class);
      if (values == null) return List.of();
      List<String> paths = new ArrayList<>();
      for (String value : values) {
        if (value != null && !value.isBlank()) paths.add(value);
      }
      return paths;
    } catch (Exception ignored) {
      return List.of();
    }
  }
}
