package com.agentcode.git;

import com.agentcode.tool.ToolResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 回合前 Git 检查点服务。通过 Git 命令行执行，不引入 JGit。
 * 新检查点保存在 {@code refs/agentcode/checkpoints}。列出时合并旧引用
 * {@code refs/codeauto/checkpoints}，避免更名前的检查点消失。
 * 使用 write-tree 和 commit-tree，不改工作区和用户真实暂存区。
 */
public class GitCheckpointService {

  private static final String CHECKPOINT_REF = "refs/agentcode/checkpoints";
  private static final String LEGACY_CHECKPOINT_REF = "refs/codeauto/checkpoints";
  private static final Duration GIT_TIMEOUT = Duration.ofSeconds(15);

  public boolean isGitRepo(Path cwd) {
    try {
      GitProcessRunner.Result result = run(cwd, "git", "rev-parse", "--git-dir");
      return result.exitCode() == 0;
    } catch (Exception e) {
      return false;
    }
  }

  /**
   * 为工作区创建检查点，返回新的提交哈希。
   * 算法：
   *   1. 把当前 git index 复制到临时 index 文件。
   *   2. 针对临时 index 执行 git add -A。
   *   3. 针对临时 index 执行 git write-tree。
   *   4. 先取新引用尖端；新引用不存在时再取旧引用尖端。
   *   5. git commit-tree <tree> [-p <parent>] -m "..."。
   *   6. git update-ref refs/agentcode/checkpoints <commit>。
   */
  public Optional<String> createCheckpoint(Path cwd, int turnNumber) {
    if (!isGitRepo(cwd)) {
      return Optional.empty();
    }
    Path tempIndex = null;
    try {
      tempIndex = prepareTemporaryIndex(cwd);

      GitProcessRunner.Result add = run(cwd, tempIndex, "git", "add", "-A");
      if (add.exitCode() != 0) {
        return Optional.empty();
      }

      GitProcessRunner.Result writeTree = run(cwd, tempIndex, "git", "write-tree");
      if (writeTree.exitCode() != 0 || writeTree.stdout().isBlank()) {
        return Optional.empty();
      }
      String treeHash = writeTree.stdout().trim();

      String parentHash = revParseRef(cwd, CHECKPOINT_REF);
      if (parentHash == null) parentHash = revParseRef(cwd, LEGACY_CHECKPOINT_REF);

      List<String> commitArgs = new ArrayList<>();
      commitArgs.add("git");
      commitArgs.add("commit-tree");
      commitArgs.add(treeHash);
      if (parentHash != null) {
        commitArgs.add("-p");
        commitArgs.add(parentHash);
      }
      commitArgs.add("-m");
      commitArgs.add("agentcode: checkpoint before turn " + turnNumber + " at " + Instant.now());

      GitProcessRunner.Result commit = run(cwd, commitArgs.toArray(new String[0]));
      if (commit.exitCode() != 0 || commit.stdout().isBlank()) {
        return Optional.empty();
      }
      String commitHash = commit.stdout().trim();

      GitProcessRunner.Result updateRef = run(cwd, "git", "update-ref", CHECKPOINT_REF, commitHash);
      if (updateRef.exitCode() != 0) {
        return Optional.empty();
      }

      return Optional.of(commitHash);
    } catch (Exception e) {
      System.err.println("[AgentCode] Checkpoint creation failed: " + e.getMessage());
      return Optional.empty();
    } finally {
      cleanupTemporaryIndex(tempIndex);
    }
  }

  public List<CheckpointEntry> listCheckpoints(Path cwd) {
    if (!isGitRepo(cwd)) {
      return List.of();
    }
    try {
      List<CheckpointEntry> entries = new ArrayList<>();
      java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
      appendRefLog(cwd, CHECKPOINT_REF, entries, seen);
      appendRefLog(cwd, LEGACY_CHECKPOINT_REF, entries, seen);
      entries.sort((left, right) -> right.timestamp().compareTo(left.timestamp()));
      return entries;
    } catch (Exception e) {
      return List.of();
    }
  }

  private String revParseRef(Path cwd, String ref) {
    GitProcessRunner.Result revParse = run(cwd, "git", "rev-parse", ref);
    if (revParse.exitCode() == 0 && !revParse.stdout().isBlank()) {
      return revParse.stdout().trim();
    }
    return null;
  }

  private void appendRefLog(
      Path cwd,
      String ref,
      List<CheckpointEntry> entries,
      java.util.Set<String> seen
  ) {
    GitProcessRunner.Result log = run(cwd, "git", "log", "--format=%H|%s|%aI", ref);
    if (log.exitCode() != 0 || log.stdout().isBlank()) return;
    for (String line : log.stdout().split("\n")) {
      line = line.trim();
      if (line.isBlank()) continue;
      String[] parts = line.split("\\|", 3);
      if (parts.length >= 3 && seen.add(parts[0])) {
        entries.add(new CheckpointEntry(parts[0], parts[1], parts[2]));
      }
    }
  }

  public ToolResult restoreCheckpoint(Path cwd, String hash) {
    if (!isGitRepo(cwd)) {
      return ToolResult.error("Not a git repository. Checkpoints are unavailable.");
    }
    try {
      GitProcessRunner.Result checkout = run(cwd, "git", "checkout", hash, "--", ".");
      if (checkout.exitCode() != 0) {
        return ToolResult.error("Failed to restore checkpoint " + shortHash(hash) + ": "
            + checkout.stderr());
      }
      return ToolResult.ok("Restored working tree to checkpoint " + shortHash(hash));
    } catch (Exception e) {
      return ToolResult.error("Checkpoint restore failed: " + e.getMessage());
    }
  }

  public ToolResult restoreFile(Path cwd, String relativeFilePath, String hash) {
    if (!isGitRepo(cwd)) {
      return ToolResult.error("Not a git repository. Checkpoints are unavailable.");
    }
    try {
      GitProcessRunner.Result checkout = run(cwd, "git", "checkout", hash, "--", relativeFilePath);
      if (checkout.exitCode() != 0) {
        return ToolResult.error("Failed to restore file " + relativeFilePath + " from checkpoint "
            + shortHash(hash) + ": " + checkout.stderr());
      }
      return ToolResult.ok("Restored " + relativeFilePath + " from checkpoint " + shortHash(hash));
    } catch (Exception e) {
      return ToolResult.error("File restore failed: " + e.getMessage());
    }
  }

  public List<String> diffCheckpoint(Path cwd, String hash) {
    if (!isGitRepo(cwd)) {
      return List.of();
    }
    try {
      GitProcessRunner.Result diff = run(cwd, "git", "diff", "--name-only", hash);
      if (diff.exitCode() != 0) return List.of();
      List<String> files = new ArrayList<>();
      for (String line : diff.stdout().split("\n")) {
        line = line.trim();
        if (!line.isBlank()) files.add(line);
      }
      Collections.sort(files);
      return files;
    } catch (Exception e) {
      return List.of();
    }
  }

  /**
   * 检查工作区是否有未提交变更（包括未跟踪文件）。
   */
  public boolean hasUncommittedChanges(Path cwd) {
    if (!isGitRepo(cwd)) return false;
    try {
      GitProcessRunner.Result status = run(cwd, "git", "status", "--porcelain");
      return status.exitCode() == 0 && !status.stdout().isBlank();
    } catch (Exception e) {
      return false;
    }
  }

  private static String shortHash(String hash) {
    return hash.length() > 7 ? hash.substring(0, 7) : hash;
  }

  private static Path prepareTemporaryIndex(Path cwd) throws Exception {
    Path tempIndex = Files.createTempFile("agentcode-git-index-", ".tmp");
    boolean copied = false;
    try {
      GitProcessRunner.Result gitDir = run(cwd, "git", "rev-parse", "--git-dir");
      if (gitDir.exitCode() == 0 && !gitDir.stdout().isBlank()) {
        Path repoGitDir = resolveGitPath(cwd, gitDir.stdout().trim());
        Path realIndex = repoGitDir.resolve("index").normalize();
        if (Files.exists(realIndex)) {
          Files.copy(realIndex, tempIndex, StandardCopyOption.REPLACE_EXISTING);
          copied = true;
        }
      }
    } catch (Exception ignored) {
      // 回退到空的临时 index。
    }
    if (!copied) {
      Files.deleteIfExists(tempIndex);
    }
    return tempIndex;
  }

  private static void cleanupTemporaryIndex(Path tempIndex) {
    if (tempIndex == null) {
      return;
    }
    try {
      Files.deleteIfExists(tempIndex);
    } catch (Exception ignored) {
      // 仅做尽力清理。
    }
  }

  private static Path resolveGitPath(Path cwd, String raw) {
    Path path = Path.of(raw);
    if (path.isAbsolute()) {
      return path.normalize();
    }
    return cwd.resolve(path).normalize();
  }

  private static GitProcessRunner.Result run(Path cwd, String... command) {
    return run(cwd, null, command);
  }

  private static GitProcessRunner.Result run(Path cwd, Path gitIndex, String... command) {
    GitProcessRunner.Result result = GitProcessRunner.run(cwd, GIT_TIMEOUT, gitIndex, command);
    return new GitProcessRunner.Result(result.exitCode(), result.stdout().trim(), result.stderr().trim());
  }

  /** 一条检查点记录。 */
  public record CheckpointEntry(String hash, String message, String timestamp) {}
}
