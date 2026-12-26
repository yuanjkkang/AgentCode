package com.agentcode.reflection;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 把最近一轮已完成经验链写到与会话 jsonl 同一目录。读写失败不阻断本轮。 */
public final class ExperienceChainStore {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final Path directory;

  public ExperienceChainStore(Path directory) {
    this.directory = directory;
  }

  public Path fileFor(String sessionId) {
    return directory.resolve(sessionId + ".experience.json");
  }

  public ExperienceChain read(String sessionId) {
    Path file = fileFor(sessionId);
    if (!Files.isRegularFile(file)) return null;
    try {
      ExperienceChain.Data data = MAPPER.readValue(file.toFile(), ExperienceChain.Data.class);
      return data == null ? null : data.toChain();
    } catch (Exception ignored) {
      // 损坏的经验链视为尚未完成一轮。
      return null;
    }
  }

  public void write(String sessionId, ExperienceChain chain) {
    try {
      Files.createDirectories(directory);
      Path file = fileFor(sessionId);
      Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writerWithDefaultPrettyPrinter()
          .writeValueAsString(ExperienceChain.Data.from(chain)) + "\n");
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (Exception error) {
      System.err.println("[AgentCode] 无法保存经验链：" + error.getMessage());
    }
  }
}
