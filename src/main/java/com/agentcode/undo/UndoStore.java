package com.agentcode.undo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class UndoStore {

  private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

  private final Path undoDir;
  private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

  public UndoStore(Path cwd) {
    this.undoDir = cwd.resolve(".agentcode").resolve("undo");
  }

  public UndoRecord save(String toolCallId, String toolName, Path absoluteFilePath, String beforeContent) throws Exception {
    lock.writeLock().lock();
    try {
      Files.createDirectories(undoDir);
      String id = UUID.randomUUID().toString().substring(0, 8);
      // 只保存工作区内的路径（相对 cwd）。
      Path cwd = CanonicalPath.resolve(undoDir.getParent().getParent()); // undoDir 是 <cwd>/.agentcode/undo
      Path normalized = CanonicalPath.resolve(absoluteFilePath);
      if (!normalized.startsWith(cwd)) {
        throw new SecurityException("Cannot save undo record for path outside workspace: " + absoluteFilePath);
      }
      String filePath = cwd.relativize(normalized).toString();
      Instant timestamp = nextTimestamp();
      UndoRecord record = new UndoRecord(
          id, toolCallId, toolName, filePath, beforeContent == null ? "" : beforeContent,
          timestamp, false);
      Path file = undoDir.resolve(id + ".json");
      Files.writeString(file, MAPPER.writeValueAsString(record));
      return record;
    } finally {
      lock.writeLock().unlock();
    }
  }

  public UndoRecord load(String id) throws Exception {
    lock.readLock().lock();
    try {
      Path file = undoDir.resolve(id + ".json");
      if (!Files.exists(file)) return null;
      return MAPPER.readValue(Files.readString(file), UndoRecord.class);
    } finally {
      lock.readLock().unlock();
    }
  }

  public List<UndoRecord> list(boolean includeUndone) throws Exception {
    lock.readLock().lock();
    try {
      if (!Files.isDirectory(undoDir)) return List.of();
      List<UndoRecord> records = new ArrayList<>();
      try (var paths = Files.list(undoDir)) {
        for (Path file : paths.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) {
          try {
            UndoRecord record = MAPPER.readValue(Files.readString(file), UndoRecord.class);
            if (includeUndone || !record.undone()) {
              records.add(record);
            }
          } catch (Exception ignored) {
            // 跳过损坏记录。
          }
        }
      }
      records.sort(Comparator.comparing(UndoRecord::timestamp));
      return records;
    } finally {
      lock.readLock().unlock();
    }
  }

  /** 返回最近一条尚未撤销、且不是由 undo 操作创建的记录（即跳过 redo 记录）。 */
  public UndoRecord getLatest() throws Exception {
    List<UndoRecord> records = list(false);
    // 从后向前找到第一条非 undo 记录
    for (int i = records.size() - 1; i >= 0; i--) {
      if (!"undo".equals(records.get(i).toolName())) {
        return records.get(i);
      }
    }
    return null;
  }

  public void markUndone(String id) throws Exception {
    lock.writeLock().lock();
    try {
      UndoRecord record = load(id);
      if (record != null) {
        Path file = undoDir.resolve(id + ".json");
        Files.writeString(file, MAPPER.writeValueAsString(record.markUndone()));
      }
    } finally {
      lock.writeLock().unlock();
    }
  }

  public void delete(String id) throws Exception {
    lock.writeLock().lock();
    try {
      Files.deleteIfExists(undoDir.resolve(id + ".json"));
    } finally {
      lock.writeLock().unlock();
    }
  }

  public int count() throws Exception {
    return list(false).size();
  }

  private Instant nextTimestamp() throws Exception {
    Instant now = Instant.now();
    if (!Files.isDirectory(undoDir)) {
      return now;
    }
    Instant latest = Instant.EPOCH;
    try (var paths = Files.list(undoDir)) {
      for (Path file : paths.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) {
        try {
          UndoRecord record = MAPPER.readValue(Files.readString(file), UndoRecord.class);
          if (record.timestamp().isAfter(latest)) {
            latest = record.timestamp();
          }
        } catch (Exception ignored) {
          // 推导单调保存时间戳时忽略损坏记录。
        }
      }
    }
    return now.isAfter(latest) ? now : latest.plusNanos(1);
  }

  /** 把保存的 filePath 解析回工作区内的绝对路径。 */
  public Path resolveFilePath(String storedPath) {
    Path cwd = CanonicalPath.resolve(undoDir.getParent().getParent());
    // 拒绝绝对路径和明显的越界写法。
    if (storedPath.contains(":") || storedPath.startsWith("/") || storedPath.startsWith("\\")) {
      throw new SecurityException("Undo path must be relative to workspace, got: " + storedPath);
    }
    Path resolved = CanonicalPath.resolve(cwd.resolve(storedPath));
    // 解析后的路径必须仍在工作区内。
    if (!resolved.startsWith(cwd)) {
      throw new SecurityException("Undo path escapes workspace: " + storedPath + " -> " + resolved);
    }
    return resolved;
  }
}
