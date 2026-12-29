package com.agentcode.tools;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathDecision;
import com.agentcode.fs.PathRuleService;
import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.fs.SecretReadRequest;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.Set;

/**
 * 工作区内文件路径访问。
 *
 * <p>{@code read_file}、{@code grep_files}、{@code glob_files} 和四个写工具共用这里的路径解析。
 * 路径一律经 {@link CanonicalPath} 规范化，并且不得逃出当前工作区。
 * 可读检查只用于读工具；写权限仍由 {@code FileReviewService} 询问。
 */
public final class WorkspaceFileAccess {
  static final int DEFAULT_READ_LINES = 1000;
  // 低于单条结果被替换成预览的阈值。
  static final int DEFAULT_READ_CHARS = 40_000;
  static final int MAX_FILE_BYTES = 10_485_760;
  static final int MAX_WALK_DEPTH = 20;
  static final Set<String> EXCLUDED_DIRS = Set.of(
      ".git", ".agentcode", "node_modules", "target", "build", "__pycache__",
      ".svn", ".hg", "dist", ".next", ".nuxt", "out", "coverage", ".nyc_output");

  private WorkspaceFileAccess() {
  }

  /** 解析结果。失败时 {@code path} 为空，{@code error} 可直接作为工具错误返回。 */
  public record ResolvedPath(Path path, String error) {
    public boolean ok() {
      return error == null;
    }
  }

  /**
   * 把用户给出的相对路径解析到工作区内，并检查可读权限。
   * 越界或无权限时失败关闭，不返回文件内容。
   */
  public static ResolvedPath resolveReadable(ToolContext context, String rawPath) {
    String requested = rawPath == null || rawPath.isBlank() ? "." : rawPath;
    Path root = CanonicalPath.resolve(context.cwd());
    Path resolved = CanonicalPath.resolve(context.cwd().resolve(requested));
    if (!resolved.startsWith(root)) {
      return new ResolvedPath(null, "Path is not allowed: " + requested);
    }
    PathRuleService rules = pathRules(context);
    PathDecision decision = rules.decide(root, resolved);
    if (!decision.allowed()) {
      if (!offerSecretRead(context, rules, root, resolved)) {
        return new ResolvedPath(null, decision.reason());
      }
    }
    PermissionManager permissions = context.permissions();
    if (permissions != null && !permissions.canRead(resolved)) {
      return new ResolvedPath(null, "Path is not allowed: " + resolved);
    }
    return new ResolvedPath(resolved, null);
  }

  /** 可能弹出敏感读取确认的调用不并行，避免同时出现多个确认。 */
  static boolean canReadInParallel(ToolContext context, com.fasterxml.jackson.databind.JsonNode input) {
    if (context == null || context.cwd() == null) return false;
    try {
      for (String field : new String[] {"path", "file_path", "filepath", "filePath"}) {
        String raw = JsonSchemas.text(input, field, "");
        if (raw.isBlank()) continue;
        Path resolved = CanonicalPath.resolve(context.cwd().resolve(raw));
        PathRuleService rules = context.pathRuleService() != null
            ? context.pathRuleService() : PathRuleService.defaultFor(context.cwd());
        if (rules.canOfferSecretRead(resolved)) return false;
      }
      return true;
    } catch (RuntimeException invalid) {
      return false;
    }
  }

  /**
   * 配置文件未发现认证字段时，询问本次是否允许读取。
   * 搜索和列目录不走这里。
   */
  static boolean offerSecretRead(ToolContext context, PathRuleService rules, Path root, Path resolved) {
    if (rules == null || !rules.canOfferSecretRead(resolved)) return false;
    SecretReadPrompt prompt = context == null ? null : context.secretReadPrompt();
    if (prompt == null) return false;
    String relative = root.relativize(resolved).toString().replace('\\', '/');
    SecretReadDecision decision = prompt.confirm(new SecretReadRequest(relative));
    return decision != null && decision.allowed();
  }

  /** 未注入路径规则时使用该工作区的默认快照，避免漏接后重新开放敏感文件。 */
  public static PathRuleService pathRules(ToolContext context) {
    Path cwd = context == null ? Path.of(".") : context.cwd();
    PathRuleService rules = context != null && context.pathRuleService() != null
        ? context.pathRuleService()
        : PathRuleService.defaultFor(cwd);
    rules.reload(cwd);
    return rules;
  }

  /**
   * 把写路径解析到工作区内。这里只做越界检查，写权限仍由 {@code FileReviewService} 询问。
   */
  public static ResolvedPath resolveWritable(ToolContext context, String rawPath) {
    if (rawPath == null || rawPath.isBlank()) {
      return new ResolvedPath(null, "path is required");
    }
    Path root = CanonicalPath.resolve(context.cwd());
    Path resolved = CanonicalPath.resolve(context.cwd().resolve(rawPath));
    if (!resolved.startsWith(root)) {
      return new ResolvedPath(null, "Path is not allowed: " + rawPath);
    }
    PathRuleService rules = pathRules(context);
    if (rules.enabled() && !rules.snapshot().valid()) {
      return new ResolvedPath(null, rules.invalidMessage());
    }
    if (rules.isSensitive(resolved)) {
      return new ResolvedPath(null, "该路径受保护，不能写入。");
    }
    return new ResolvedPath(resolved, null);
  }

  /** 读取磁盘原文，供 TUI {@code /patch} 使用，避免把带行号的阅读结果写回文件。 */
  public static String readRaw(ToolContext context, String rawPath) throws Exception {
    ResolvedPath resolved = resolveReadable(context, rawPath);
    if (!resolved.ok()) {
      throw new IllegalArgumentException(resolved.error());
    }
    Path file = resolved.path();
    if (!Files.exists(file)) {
      throw new IllegalArgumentException("File not found: " + rawPath);
    }
    if (!Files.isRegularFile(file)) {
      throw new IllegalArgumentException("Not a regular file: " + rawPath);
    }
    long size = Files.size(file);
    if (size > MAX_FILE_BYTES) {
      throw new IllegalArgumentException("File is too large to read (" + (size / 1_048_576) + " MB): " + rawPath);
    }
    return Files.readString(file);
  }

  static boolean isExcluded(Path path) {
    for (int i = 0; i < path.getNameCount(); i++) {
      if (EXCLUDED_DIRS.contains(path.getName(i).toString())) {
        return true;
      }
    }
    return false;
  }

  static boolean matchesGlob(Path searchRoot, Path candidate, String glob) {
    if (glob == null || glob.isBlank()) return true;
    Path relative = searchRoot.relativize(candidate);
    PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
    return matcher.matches(relative) || matcher.matches(candidate.getFileName());
  }
}
