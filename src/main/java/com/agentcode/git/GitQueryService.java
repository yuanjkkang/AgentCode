package com.agentcode.git;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 面向任意仓库目录的只读 Git 查询。
 *
 * <p>只调用 {@link GitProcessRunner}，不修改暂存区、不提交、不推送。
 * 非仓库时由工具层返回说明，而不是把整轮任务打成失败。
 */
public final class GitQueryService {
  public static final int MAX_STATUS_FILES = 200;
  public static final int MAX_DIFF_LINES = 400;
  public static final int DEFAULT_LOG_COUNT = 20;
  public static final int MAX_LOG_COUNT = 50;
  private static final Duration TIMEOUT = Duration.ofSeconds(15);

  public boolean isGitRepository(Path workspaceRoot) {
    Path root = CanonicalPath.resolve(workspaceRoot);
    GitProcessRunner.Result result = GitProcessRunner.run(
        root, TIMEOUT, "git", "rev-parse", "--is-inside-work-tree");
    return result.ok() && "true".equals(result.stdout().trim());
  }

  public GitStatusSnapshot readStatus(Path workspaceRoot) {
    Path root = CanonicalPath.resolve(workspaceRoot);
    PathRuleService rules = rulesFor(root);
    String branch = readBranch(root);
    boolean detached = "HEAD".equals(branch);
    GitProcessRunner.Result status = GitProcessRunner.run(
        root, TIMEOUT, "git", "status", "--porcelain=v1");
    List<GitChangedFile> files = new ArrayList<>();
    if (status.ok()) {
      for (String line : status.stdout().replace("\r", "").lines().toList()) {
        if (line.length() < 4) continue;
        String code = line.substring(0, 2).trim();
        String path = line.substring(3);
        files.add(new GitChangedFile(protectPath(root, path, rules), code.isBlank() ? line.substring(0, 2) : code));
      }
    }
    return new GitStatusSnapshot(branch, detached, List.copyOf(files));
  }

  public String readDiff(Path workspaceRoot, String relativePath, boolean staged) {
    Path root = CanonicalPath.resolve(workspaceRoot);
    PathRuleService rules = rulesFor(root);
    if (rules.enabled() && !rules.snapshot().valid()) {
      return rules.invalidMessage();
    }
    if (relativePath != null && !relativePath.isBlank()
        && rules.isSensitive(CanonicalPath.resolve(root.resolve(relativePath)))) {
      return "受保护";
    }
    List<String> command = new ArrayList<>();
    command.add("git");
    command.add("diff");
    command.add("--no-ext-diff");
    if (staged) command.add("--cached");
    if (relativePath != null && !relativePath.isBlank()) {
      command.add("--");
      command.add(relativePath);
    }
    GitProcessRunner.Result result = GitProcessRunner.run(root, TIMEOUT, command.toArray(String[]::new));
    if (!result.ok() && result.stdout().isBlank()) {
      return result.message();
    }
    return redactDiff(root, result.stdout(), rules);
  }

  /** 展示前重新加载忽略文件，并与读文件共用同一份路径规则。 */
  public static PathRuleService rulesFor(Path workspaceRoot) {
    Path root = CanonicalPath.resolve(workspaceRoot);
    PathRuleService rules = PathRuleService.defaultFor(root);
    rules.reload(root);
    return rules;
  }

  public static String protectPath(Path workspaceRoot, String relativePath, PathRuleService rules) {
    if (relativePath == null || relativePath.isBlank() || rules == null) return relativePath;
    String path = relativePath;
    int arrow = path.indexOf(" -> ");
    String candidate = arrow >= 0 ? path.substring(arrow + 4) : path;
    if (candidate.startsWith("\"") && candidate.endsWith("\"") && candidate.length() >= 2) {
      candidate = candidate.substring(1, candidate.length() - 1);
    }
    Path resolved = CanonicalPath.resolve(CanonicalPath.resolve(workspaceRoot).resolve(candidate));
    return rules.isSensitive(resolved) ? "受保护" : relativePath;
  }

  static String redactDiff(Path workspaceRoot, String diff, PathRuleService rules) {
    if (diff == null || diff.isBlank() || rules == null || !rules.enabled()) return diff;
    String[] lines = diff.replace("\r", "").split("\n", -1);
    StringBuilder out = new StringBuilder();
    boolean hiding = false;
    for (String line : lines) {
      if (line.startsWith("diff --git ")) {
        hiding = sensitiveDiffHeader(workspaceRoot, line, rules);
        if (hiding) {
          if (out.length() > 0) out.append('\n');
          out.append("受保护");
        } else {
          if (out.length() > 0) out.append('\n');
          out.append(line);
        }
        continue;
      }
      if (hiding) continue;
      if (out.length() > 0 || !line.isEmpty()) {
        if (out.length() > 0) out.append('\n');
        out.append(line);
      }
    }
    return out.toString();
  }

  private static boolean sensitiveDiffHeader(Path workspaceRoot, String header, PathRuleService rules) {
    String[] parts = header.split(" ");
    if (parts.length < 4) return false;
    String path = parts[3].startsWith("b/") ? parts[3].substring(2) : parts[3];
    return rules.isSensitive(CanonicalPath.resolve(CanonicalPath.resolve(workspaceRoot).resolve(path)));
  }

  public List<GitCommitSummary> readRecentCommits(Path workspaceRoot, int maxCount) {
    Path root = CanonicalPath.resolve(workspaceRoot);
    int bounded = maxCount <= 0 ? DEFAULT_LOG_COUNT : Math.min(maxCount, MAX_LOG_COUNT);
    GitProcessRunner.Result result = GitProcessRunner.run(
        root, TIMEOUT, "git", "log", "-n", Integer.toString(bounded),
        "--date=iso-strict", "--format=%h%x1f%an%x1f%ad%x1f%s");
    List<GitCommitSummary> commits = new ArrayList<>();
    if (!result.ok()) return List.of();
    for (String line : result.stdout().replace("\r", "").lines().toList()) {
      String[] parts = line.split("\u001f", 4);
      if (parts.length < 4) continue;
      commits.add(new GitCommitSummary(parts[0], parts[1], parts[2], parts[3]));
    }
    return List.copyOf(commits);
  }

  private static String readBranch(Path root) {
    GitProcessRunner.Result result = GitProcessRunner.run(
        root, TIMEOUT, "git", "rev-parse", "--abbrev-ref", "HEAD");
    if (!result.ok() || result.stdout().isBlank()) return "HEAD";
    return result.stdout().trim();
  }
}
