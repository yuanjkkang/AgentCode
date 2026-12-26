package com.agentcode.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 把会话策略状态写到与会话 jsonl 同一目录。读写失败不阻断本轮。 */
public final class SessionStrategyStore {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final Path directory;

  public SessionStrategyStore(Path directory) {
    this.directory = directory;
  }

  public Path fileFor(String sessionId) {
    return directory.resolve(sessionId + ".strategy.json");
  }

  public SessionStrategyState.Data read(String sessionId) {
    Path file = fileFor(sessionId);
    if (!Files.isRegularFile(file)) return new SessionStrategyState.Data();
    try {
      SessionStrategyState.Data data = MAPPER.readValue(file.toFile(), SessionStrategyState.Data.class);
      return data == null ? new SessionStrategyState.Data() : data;
    } catch (Exception ignored) {
      // 损坏的策略文件视为空状态，不阻断启动。
      return new SessionStrategyState.Data();
    }
  }

  public void write(String sessionId, SessionStrategyState.Data data) {
    try {
      Files.createDirectories(directory);
      Path file = fileFor(sessionId);
      Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(data) + "\n");
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (Exception error) {
      System.err.println("[AgentCode] 无法保存会话策略：" + error.getMessage());
    }
  }
}
