package com.agentcode.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.WorkspaceRelativePath;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 本会话仍然有效的阅读证据。
 *
 * <p>文件变更后旧证据失效。损坏或工作区不一致时按记录丢失处理，不阻断恢复。
 */
public final class EvidenceLedger {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final String sessionId;
  private final Path directory;
  private Path workspace;
  private final List<EvidenceRecord> records = new ArrayList<>();

  private EvidenceLedger(String sessionId, Path directory, Path workspace) {
    this.sessionId = sessionId;
    this.directory = directory;
    this.workspace = workspace == null ? null : CanonicalPath.resolve(workspace);
  }

  public static EvidenceLedger inMemory(Path workspace) {
    return new EvidenceLedger("memory", null, workspace);
  }

  public static EvidenceLedger load(Path directory, String sessionId, Path workspace) {
    EvidenceLedger ledger = new EvidenceLedger(sessionId, directory, workspace);
    ledger.readFile();
    return ledger;
  }

  public static void fork(Path directory, String parentId, String childId, Path workspace) {
    if (directory == null || parentId == null || childId == null) return;
    Path source = directory.resolve(parentId + ".evidence.json");
    Path target = directory.resolve(childId + ".evidence.json");
    try {
      if (Files.isRegularFile(source)) {
        Files.createDirectories(directory);
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
      }
    } catch (Exception error) {
      System.err.println("[AgentCode] 无法复制阅读证据：" + error.getMessage());
    }
  }

  public synchronized void record(Path cwd, String relativePath, EvidenceKind kind) {
    if (relativePath == null || relativePath.isBlank() || kind == null) return;
    if (!sameWorkspace(cwd)) return;
    String path = WorkspaceRelativePath.normalize(cwd, relativePath);
    String fingerprint = fingerprint(cwd, path);
    // 对不上现有文件的路径没有可用指纹，不入账。
    if (fingerprint.isBlank()) return;
    records.removeIf(record -> record.path().equals(path) && record.kind() == kind);
    records.add(new EvidenceRecord(path, kind, fingerprint));
    save();
  }

  public synchronized void recordExploreReads(Path cwd, List<String> readPaths, List<String> unfinished) {
    if (readPaths == null) return;
    List<String> scopes = new ArrayList<>();
    if (unfinished != null) {
      for (String scope : unfinished) scopes.add(WorkspaceRelativePath.normalize(cwd, scope));
    }
    for (String raw : readPaths) {
      String path = WorkspaceRelativePath.normalize(cwd, raw);
      if (path.isEmpty() || inUnfinished(path, scopes)) continue;
      record(cwd, path, EvidenceKind.EXPLORE);
    }
  }

  public synchronized boolean hasBehaviorEvidence(Path cwd, String relativePath) {
    return validKinds(cwd, relativePath).stream()
        .anyMatch(kind -> kind == EvidenceKind.READ || kind == EvidenceKind.EXPLORE);
  }

  public synchronized boolean hasAnyValid(Path cwd, String relativePath) {
    return !validKinds(cwd, relativePath).isEmpty();
  }

  public synchronized boolean hasOnlySearchEvidence(Path cwd, String relativePath) {
    List<EvidenceKind> kinds = validKinds(cwd, relativePath);
    if (kinds.isEmpty()) return false;
    return kinds.stream().allMatch(kind -> kind == EvidenceKind.SEARCH || kind == EvidenceKind.QUERY);
  }

  public synchronized boolean hasWriteEvidence(Path cwd, String relativePath) {
    return validKinds(cwd, relativePath).contains(EvidenceKind.WRITE);
  }

  public synchronized boolean knowsPath(String relativePath) {
    if (relativePath == null || records.isEmpty()) return false;
    if (records.stream().anyMatch(record -> record.path().equals(relativePath))) return true;
    String path = WorkspaceRelativePath.normalize(workspace, relativePath);
    if (path.isEmpty()) return false;
    return records.stream().anyMatch(record -> record.path().equals(path));
  }

  public synchronized void invalidatePath(Path cwd, String relativePath) {
    if (relativePath == null || relativePath.isBlank()) return;
    String path = WorkspaceRelativePath.normalize(cwd == null ? workspace : cwd, relativePath);
    records.removeIf(record -> record.path().equals(path));
    save();
  }

  public synchronized void switchWorkspace(Path next) {
    records.clear();
    workspace = next == null ? null : CanonicalPath.resolve(next);
    directoryStopUsingOldFile();
  }

  public synchronized void save() {
    if (directory == null || sessionId == null || sessionId.isBlank()) return;
    try {
      Files.createDirectories(directory);
      ObjectNode root = MAPPER.createObjectNode();
      root.put("workspace", workspace == null ? "" : workspace.toString());
      ArrayNode items = root.putArray("records");
      for (EvidenceRecord record : records) {
        ObjectNode item = items.addObject();
        item.put("path", record.path());
        item.put("kind", record.kind().name());
        item.put("fingerprint", record.fingerprint() == null ? "" : record.fingerprint());
      }
      Path file = directory.resolve(sessionId + ".evidence.json");
      Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n");
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (Exception error) {
      System.err.println("[AgentCode] 无法保存阅读证据：" + error.getMessage());
    }
  }

  private void readFile() {
    if (directory == null || sessionId == null || sessionId.isBlank()) return;
    Path file = directory.resolve(sessionId + ".evidence.json");
    if (!Files.isRegularFile(file)) return;
    try {
      JsonNode root = MAPPER.readTree(file.toFile());
      String stored = root.path("workspace").asText("");
      if (workspace != null && !stored.isBlank()
          && !CanonicalPath.resolve(Path.of(stored)).equals(workspace)) {
        records.clear();
        return;
      }
      for (JsonNode item : root.path("records")) {
        String path = item.path("path").asText("");
        String kindName = item.path("kind").asText("");
        String fingerprint = item.path("fingerprint").asText("");
        if (path.isBlank() || kindName.isBlank()) continue;
        EvidenceKind kind = EvidenceKind.valueOf(kindName);
        // 旧账本可能存了绝对路径或缺少目录前缀的路径，加载时逐条归一。
        String normalized = WorkspaceRelativePath.normalize(workspace, path);
        if (normalized.isEmpty() || !Files.isRegularFile(workspace.resolve(normalized))) continue;
        records.removeIf(record -> record.path().equals(normalized) && record.kind() == kind);
        records.add(new EvidenceRecord(normalized, kind, fingerprint));
      }
    } catch (Exception ignored) {
      records.clear();
    }
  }

  private List<EvidenceKind> validKinds(Path cwd, String relativePath) {
    List<EvidenceKind> kinds = new ArrayList<>();
    if (relativePath == null || relativePath.isBlank() || !sameWorkspace(cwd)) return kinds;
    String path = WorkspaceRelativePath.normalize(cwd, relativePath);
    if (records.stream().noneMatch(record -> record.path().equals(path))) return kinds;
    String current = fingerprint(cwd, path);
    if (current.isBlank()) return kinds;
    for (EvidenceRecord record : records) {
      if (!record.path().equals(path)) continue;
      if (current.equals(record.fingerprint())) kinds.add(record.kind());
    }
    return kinds;
  }

  private boolean sameWorkspace(Path cwd) {
    if (workspace == null || cwd == null) return workspace == null;
    return CanonicalPath.resolve(cwd).equals(workspace);
  }

  private void directoryStopUsingOldFile() {
    // 切换工作区后不再读写旧文件；新工作区重新记录。
  }

  private static boolean inUnfinished(String path, List<String> unfinished) {
    if (path == null || unfinished == null || unfinished.isEmpty()) return false;
    for (String prefix : unfinished) {
      if (prefix == null || prefix.isBlank()) continue;
      if (path.equals(prefix) || path.startsWith(prefix + "/")) {
        return true;
      }
    }
    return false;
  }

  static String fingerprint(Path cwd, String relativePath) {
    if (cwd == null || relativePath == null || relativePath.isBlank()) return "";
    try {
      Path file = CanonicalPath.resolve(cwd).resolve(relativePath).normalize();
      if (!file.startsWith(CanonicalPath.resolve(cwd)) || !Files.isRegularFile(file)) return "";
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(Files.readAllBytes(file));
      return HexFormat.of().formatHex(digest.digest());
    } catch (Exception ignored) {
      return "";
    }
  }
}
