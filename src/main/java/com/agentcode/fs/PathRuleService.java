package com.agentcode.fs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 工作区路径规则：内置排除目录、{@code .agentcodeignore} 和敏感文件名单。
 *
 * <p>默认开启。未显式关闭时，即使调用方仍使用旧的二参 {@code ToolContext}，
 * 读文件和搜索也必须拒绝敏感文件。{@link #disabled()} 只给需要第一期排除目录行为的测试使用。
 */
public final class PathRuleService {
  static final Set<String> EXCLUDED_DIRS = Set.of(
      ".git", ".agentcode", "node_modules", "target", "build", "__pycache__",
      ".svn", ".hg", "dist", ".next", ".nuxt", "out", "coverage", ".nyc_output");
  private static final Map<Path, PathRuleService> DEFAULTS = new ConcurrentHashMap<>();
  private static final Set<String> SENSITIVE_NAMES = Set.of(
      ".env", ".env.local", ".env.development", ".env.production", ".env.test",
      "id_rsa", "id_ed25519", "id_ecdsa",
      ".npmrc", ".pypirc", ".netrc",
      "credentials", "secrets", "kubeconfig");
  private static final Set<String> SENSITIVE_SUFFIXES = Set.of(".pem", ".key", ".p12", ".keystore");
  private static final Set<String> ENV_EXAMPLES = Set.of(".env.example", ".env.sample", ".env.template");
  private static final Set<String> SECRET_READ_NAMES = Set.of(".npmrc", ".pypirc", ".netrc");
  /** 这些项目产物需要被模型按路径读回，不能因为落在 .agentcode 下就一律拒绝。 */
  private static final Set<String> READABLE_PROJECT_ARTIFACTS = Set.of("compacted", "bullets", "reflections");

  private final boolean enabled;
  private final Path workspaceRoot;
  // 快照和规则整体替换，并行读取不会看到一半新一半旧。
  private volatile LoadedRules loaded = new LoadedRules(PathRuleSnapshot.ok(List.of()), List.of());

  private record LoadedRules(PathRuleSnapshot snapshot, List<CompiledRule> rules) {
  }

  private PathRuleService(boolean enabled, Path workspaceRoot) {
    this.enabled = enabled;
    this.workspaceRoot = workspaceRoot == null ? null : CanonicalPath.resolve(workspaceRoot);
  }

  /** 返回该工作区当前快照，不每次新建一份空规则。 */
  public static PathRuleService defaultFor(Path workspaceRoot) {
    Path root = CanonicalPath.resolve(workspaceRoot);
    return DEFAULTS.computeIfAbsent(root, PathRuleService::enabledFor);
  }

  /** 仅供需要第一期排除目录行为的测试使用。生产代码不得调用。 */
  public static PathRuleService disabled() {
    return new PathRuleService(false, null);
  }

  public synchronized PathRuleSnapshot reload(Path workspaceRoot) {
    if (!enabled) {
      return publish(PathRuleSnapshot.ok(List.of()), List.of());
    }
    Path root = CanonicalPath.resolve(workspaceRoot == null ? this.workspaceRoot : workspaceRoot);
    Path ignoreFile = root.resolve(".agentcodeignore");
    if (!Files.isRegularFile(ignoreFile)) {
      return publish(PathRuleSnapshot.ok(List.of()), List.of());
    }
    try {
      List<String> patterns = new ArrayList<>();
      List<String> invalid = new ArrayList<>();
      List<CompiledRule> compiled = new ArrayList<>();
      int lineNo = 0;
      for (String raw : Files.readAllLines(ignoreFile)) {
        lineNo++;
        String line = raw.trim();
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue;
        try {
          compiled.add(CompiledRule.compile(line));
          patterns.add(line);
        } catch (RuntimeException invalidRule) {
          invalid.add("第 " + lineNo + " 行：" + raw);
        }
      }
      if (!invalid.isEmpty()) {
        return publish(PathRuleSnapshot.invalid(invalid), List.of());
      }
      return publish(PathRuleSnapshot.ok(patterns), List.copyOf(compiled));
    } catch (Exception error) {
      return publish(PathRuleSnapshot.invalid(List.of("无法读取 .agentcodeignore")), List.of());
    }
  }

  private PathRuleSnapshot publish(PathRuleSnapshot snapshot, List<CompiledRule> rules) {
    loaded = new LoadedRules(snapshot, rules);
    return snapshot;
  }

  public PathDecision decide(Path workspaceRoot, Path target) {
    if (target == null) return PathDecision.deny("Path is not allowed");
    Path root = CanonicalPath.resolve(workspaceRoot);
    Path resolved = CanonicalPath.resolve(target);
    if (!resolved.startsWith(root)) {
      return PathDecision.deny("Path is not allowed: " + target);
    }
    if (!enabled) return PathDecision.allow();
    if (!loaded.snapshot().valid()) {
      return PathDecision.deny(invalidMessage());
    }
    if ((isExcludedDir(resolved) && !isReadableProjectArtifact(root, resolved))
        || matchesIgnore(root, resolved) || isSensitive(resolved)) {
      return PathDecision.deny("该路径受保护，不能访问。");
    }
    return PathDecision.allow();
  }

  /** 搜索、列目录用：命中规则则跳过，不把路径交给调用方。 */
  public boolean shouldSkip(Path workspaceRoot, Path target) {
    if (!enabled) return false;
    if (target == null) return true;
    Path resolved = CanonicalPath.resolve(target);
    if (isExcludedDir(resolved)) return true;
    return !decide(workspaceRoot, target).allowed();
  }

  /** 只统计忽略规则和敏感文件，不把内置排除目录算进跳过数量。 */
  public boolean countsAsProtectedSkip(Path workspaceRoot, Path target) {
    if (!enabled || target == null) return false;
    Path root = CanonicalPath.resolve(workspaceRoot);
    Path resolved = CanonicalPath.resolve(target);
    if (!resolved.startsWith(root) || resolved.equals(root)) return false;
    if (!loaded.snapshot().valid()) return false;
    return matchesIgnore(root, resolved) || isSensitive(resolved);
  }

  public static String skipSummary(int skipped) {
    if (skipped <= 0) return "";
    return "[跳过 " + skipped + " 个受保护路径]";
  }

  public boolean isSensitive(Path target) {
    if (!enabled || target == null || target.getFileName() == null) return false;
    String name = target.getFileName().toString();
    if (ENV_EXAMPLES.contains(name)) return false;
    if (SENSITIVE_NAMES.contains(name)) return true;
    String lower = name.toLowerCase(Locale.ROOT);
    for (String suffix : SENSITIVE_SUFFIXES) {
      if (lower.endsWith(suffix)) return true;
    }
    return false;
  }

  public boolean canOfferSecretRead(Path target) {
    if (!enabled || target == null || target.getFileName() == null) return false;
    if (!SECRET_READ_NAMES.contains(target.getFileName().toString())) return false;
    return !hasAuthFields(target);
  }

  /**
   * 本地检查配置文件是否含认证字段。原文只留在本方法内，不进入工具结果。
   * 读不到文件时按含认证字段处理，失败关闭。
   */
  public boolean hasAuthFields(Path target) {
    if (target == null || !Files.isRegularFile(target)) return true;
    try {
      String text = Files.readString(target);
      return text.contains("_auth") || text.contains("_authToken") || text.contains("_password");
    } catch (Exception ignored) {
      return true;
    }
  }

  /** 命令敏感文件检查结果。{@code allowedReads} 只包含本次同意读取的配置文件。 */
  public record SensitiveCommandDecision(String denialReason, java.util.List<Path> allowedReads) {
    public SensitiveCommandDecision {
      allowedReads = allowedReads == null ? java.util.List.of() : java.util.List.copyOf(allowedReads);
    }

    public boolean denied() {
      return denialReason != null && !denialReason.isBlank();
    }
  }

  /**
   * 命令若明确点名敏感文件则拒绝。{@code .npmrc} 等配置文件在本次同意前同样拒绝。
   * 返回 {@code null} 表示可以继续走原有命令审批。
   */
  public String refuseSensitiveCommand(Path workspaceRoot, String command, java.util.List<String> parts,
      SecretReadPrompt prompt) {
    SensitiveCommandDecision decision = inspectSensitiveCommand(workspaceRoot, command, parts, prompt);
    return decision.denied() ? decision.denialReason() : null;
  }

  /** 检查命令是否点名敏感文件，并带回本次同意读取的配置文件。 */
  public SensitiveCommandDecision inspectSensitiveCommand(Path workspaceRoot, String command,
      java.util.List<String> parts, SecretReadPrompt prompt) {
    if (!enabled) return new SensitiveCommandDecision(null, java.util.List.of());
    if (!loaded.snapshot().valid()) return new SensitiveCommandDecision(invalidMessage(), java.util.List.of());
    Path root = CanonicalPath.resolve(workspaceRoot);
    java.util.LinkedHashSet<Path> named = new java.util.LinkedHashSet<>();
    collectNamedPaths(root, command, named);
    if (parts != null) {
      for (String part : parts) collectNamedPaths(root, part, named);
    }
    SecretReadPrompt resolvedPrompt = prompt == null ? RejectingSecretReadPrompt.INSTANCE : prompt;
    java.util.ArrayList<Path> allowed = new java.util.ArrayList<>();
    for (Path target : named) {
      if (!isSensitive(target)) continue;
      if (canOfferSecretRead(target)) {
        SecretReadDecision decision = resolvedPrompt.confirm(new SecretReadRequest(displayPath(root, target)));
        if (decision != null && decision.allowed()) {
          allowed.add(target);
          continue;
        }
      }
      return new SensitiveCommandDecision("该路径受保护，不能访问。", java.util.List.of());
    }
    return new SensitiveCommandDecision(null, allowed);
  }

  private void collectNamedPaths(Path root, String text, java.util.Set<Path> named) {
    if (text == null || text.isBlank()) return;
    for (String token : text.split("[\\s\"'`=,:;|&<>()]+")) {
      if (token.isBlank() || token.startsWith("-")) continue;
      String cleaned = token.replace('\\', '/');
      int slash = cleaned.lastIndexOf('/');
      String name = slash >= 0 ? cleaned.substring(slash + 1) : cleaned;
      Path candidate = CanonicalPath.resolve(root.resolve(cleaned));
      if (isSensitive(candidate)) {
        named.add(candidate);
        continue;
      }
      // 工作区内的相对点名仍按文件名拦截，避免漏掉尚未解析到的同名敏感文件。
      if (candidate.startsWith(root) && isSensitive(root.resolve(name))) {
        named.add(CanonicalPath.resolve(root.resolve(name)));
      }
    }
  }

  public boolean enabled() {
    return enabled;
  }

  public PathRuleSnapshot snapshot() {
    return loaded.snapshot();
  }

  public String invalidMessage() {
    if (loaded.snapshot().valid()) return null;
    return "忽略文件无法解析：" + String.join("；", loaded.snapshot().invalidLines())
        + "。请修正 .agentcodeignore 后再阅读、搜索或改文件。";
  }

  private static String displayPath(Path root, Path target) {
    if (target.startsWith(root)) {
      return root.relativize(target).toString().replace('\\', '/');
    }
    return target.toString();
  }

  private boolean isExcludedDir(Path path) {
    for (int i = 0; i < path.getNameCount(); i++) {
      if (EXCLUDED_DIRS.contains(path.getName(i).toString())) return true;
    }
    return false;
  }

  /** 压缩产物、Bullet 和反思允许直接阅读；配置和 Token 仍拒绝。 */
  private boolean isReadableProjectArtifact(Path root, Path resolved) {
    Path project = root.resolve(".agentcode");
    if (!resolved.startsWith(project) || resolved.equals(project)) return false;
    Path relative = project.relativize(resolved);
    if (relative.getNameCount() == 0) return false;
    return READABLE_PROJECT_ARTIFACTS.contains(relative.getName(0).toString());
  }

  private boolean matchesIgnore(Path root, Path target) {
    if (!target.startsWith(root) || target.equals(root)) return false;
    String relative = root.relativize(target).toString().replace('\\', '/');
    for (CompiledRule rule : loaded.rules()) {
      if (rule.matches(relative)) return true;
    }
    return false;
  }

  private static PathRuleService enabledFor(Path workspaceRoot) {
    PathRuleService service = new PathRuleService(true, workspaceRoot);
    service.reload(workspaceRoot);
    return service;
  }

  private record CompiledRule(Pattern pattern, boolean directoryOnly, boolean basenameOnly) {
    static CompiledRule compile(String raw) {
      String pattern = raw;
      boolean directoryOnly = pattern.endsWith("/");
      if (directoryOnly) pattern = pattern.substring(0, pattern.length() - 1);
      if (pattern.isBlank()) throw new IllegalArgumentException("empty pattern");
      boolean basenameOnly = !pattern.contains("/");
      String regex = globToRegex(pattern);
      try {
        return new CompiledRule(Pattern.compile(regex), directoryOnly, basenameOnly);
      } catch (PatternSyntaxException error) {
        throw new IllegalArgumentException(error.getMessage(), error);
      }
    }

    boolean matches(String relative) {
      String path = relative.endsWith("/") ? relative.substring(0, relative.length() - 1) : relative;
      if (basenameOnly) {
        String[] segments = path.split("/");
        for (int i = 0; i < segments.length; i++) {
          if (!pattern.matcher(segments[i]).matches()) continue;
          // 目录规则命中某一段后，该目录及其子路径都排除。
          if (!directoryOnly || i < segments.length) return true;
        }
        return false;
      }
      if (pattern.matcher(path).matches()) return true;
      if (!directoryOnly) return false;
      String[] segments = path.split("/");
      StringBuilder prefix = new StringBuilder();
      for (int i = 0; i < segments.length; i++) {
        if (i > 0) prefix.append('/');
        prefix.append(segments[i]);
        if (pattern.matcher(prefix.toString()).matches()) return true;
      }
      return false;
    }

    private static String globToRegex(String glob) {
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < glob.length(); i++) {
        char c = glob.charAt(i);
        if (c == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
          out.append(".*");
          i++;
          if (i + 1 < glob.length() && glob.charAt(i + 1) == '/') i++;
        } else if (c == '*') {
          out.append("[^/]*");
        } else if (c == '?') {
          out.append("[^/]");
        } else if ("\\.+-^$|".indexOf(c) >= 0) {
          out.append('\\').append(c);
        } else {
          out.append(c);
        }
      }
      return out.toString();
    }
  }
}
