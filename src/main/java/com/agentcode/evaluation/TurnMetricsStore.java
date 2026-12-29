package com.agentcode.evaluation;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** 把每轮统计写到会话目录。读写失败只记日志，不阻断本轮。 */
public final class TurnMetricsStore {
  static final int MAX_TURNS = 200;
  private static final ObjectMapper MAPPER = new ObjectMapper()
      .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
  private final Path directory;

  public TurnMetricsStore(Path directory) {
    this.directory = directory;
  }

  private Path fileFor(String sessionId) {
    return directory.resolve(sessionId + ".metrics.json");
  }

  public List<TurnMetrics> read(String sessionId) {
    if (directory == null || sessionId == null) return List.of();
    Path file = fileFor(sessionId);
    if (!Files.isRegularFile(file)) return List.of();
    try {
      List<TurnMetrics> list = MAPPER.readValue(file.toFile(), new TypeReference<List<TurnMetrics>>() { });
      return list == null ? List.of() : list;
    } catch (Exception error) {
      System.err.println("[AgentCode] 读取耗时统计失败：" + error.getMessage());
      return List.of();
    }
  }

  public synchronized void append(String sessionId, TurnMetrics metrics) {
    if (directory == null || sessionId == null) return;
    try {
      List<TurnMetrics> list = new ArrayList<>(read(sessionId));
      list.add(metrics);
      if (list.size() > MAX_TURNS) list = list.subList(list.size() - MAX_TURNS, list.size());
      Files.createDirectories(directory);
      Path file = fileFor(sessionId);
      Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writeValueAsString(list) + "\n");
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (Exception error) {
      System.err.println("[AgentCode] 保存耗时统计失败：" + error.getMessage());
    }
  }

  public void delete(String sessionId) {
    try {
      Files.deleteIfExists(fileFor(sessionId));
    } catch (Exception error) {
      System.err.println("[AgentCode] 删除耗时统计失败：" + error.getMessage());
    }
  }
}
