package com.agentcode.context;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 为执行工作区生成、按内容指纹复用和失效结构摘要。
 */
public final class RepoMapService {
  static final int TOKEN_BUDGET = 2000;
  static final String TRUNCATED_MARK = "[repo map truncated]";
  static final String TASK_TRIM_MARK = "已按当前任务裁剪";
  private static final Set<String> SOURCE_SUFFIXES = Set.of(
      ".java", ".kt", ".kts", ".py", ".js", ".jsx", ".ts", ".tsx", ".go", ".rs", ".c", ".h", ".cc",
      ".cpp", ".hpp", ".cs", ".rb", ".php", ".swift", ".scala");
  private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");
  private static final Pattern TYPE = Pattern.compile(
      "(?m)^\\s*(?:public|protected|private)?\\s*(?:static\\s+)?(?:final\\s+)?(?:abstract\\s+)?"
          + "(class|interface|enum|record)\\s+(\\w+)");
  private static final Pattern METHOD = Pattern.compile(
      "(?m)^\\s*(public|protected|private)\\s+(?:static\\s+)?(?:final\\s+)?(?:synchronized\\s+)?"
          + "(?:native\\s+)?(?:abstract\\s+)?([\\w.<>,\\[\\]?\\s]+?)\\s+(\\w+)\\s*\\(([^)]*)\\)");
  private static final Pattern OTHER_TYPE = Pattern.compile(
      "(?m)^\\s*(?:export\\s+)?(?:async\\s+)?(?:class|interface|type|struct|enum|fn|def|function)\\s+(\\w+)");

  private final Map<Path, CachedMap> cache = new ConcurrentHashMap<>();
  private final Set<Path> invalidated = ConcurrentHashMap.newKeySet();

  public RepoMapSnapshot snapshot(Path executionCwd) {
    return snapshot(executionCwd, RepoMapRankHint.NONE);
  }

  public RepoMapSnapshot snapshot(Path executionCwd, RepoMapRankHint hint) {
    if (executionCwd == null) return new RepoMapSnapshot("", false, false);
    RepoMapRankHint rankHint = hint == null ? RepoMapRankHint.NONE : hint;
    try {
      Path root = CanonicalPath.resolve(executionCwd);
      PathRuleService rules = PathRuleService.defaultFor(root);
      rules.reload(root);
      if (!rules.snapshot().valid()) {
        return new RepoMapSnapshot("", false, true);
      }
      List<SourceFile> files = scan(root, rules);
      String fingerprint = fingerprint(files);
      CachedMap cached = cache.get(root);
      if (cached != null && !invalidated.contains(root) && fingerprint.equals(cached.fingerprint())
          && rankHint.equals(cached.hint())) {
        return cached.snapshot();
      }
      RepoMapSnapshot built = build(files, rankHint);
      cache.put(root, new CachedMap(fingerprint, rankHint, built));
      invalidated.remove(root);
      return built;
    } catch (Exception error) {
      return new RepoMapSnapshot("", false, true);
    }
  }

  public void invalidate(Path executionCwd) {
    if (executionCwd == null) return;
    invalidated.add(CanonicalPath.resolve(executionCwd));
  }

  private static List<SourceFile> scan(Path root, PathRuleService rules) throws Exception {
    List<SourceFile> files = new ArrayList<>();
    Files.walkFileTree(root, new SimpleFileVisitor<>() {
      @Override
      public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
        if (dir.equals(root)) return FileVisitResult.CONTINUE;
        if (Files.isSymbolicLink(dir) && !inside(root, dir)) return FileVisitResult.SKIP_SUBTREE;
        if (rules.shouldSkip(root, dir)) return FileVisitResult.SKIP_SUBTREE;
        return FileVisitResult.CONTINUE;
      }

      @Override
      public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
        if (!inside(root, file) || rules.shouldSkip(root, file)) return FileVisitResult.CONTINUE;
        String name = file.getFileName() == null ? "" : file.getFileName().toString();
        if (!isSource(name)) return FileVisitResult.CONTINUE;
        try {
          String relative = root.relativize(CanonicalPath.resolve(file)).toString().replace('\\', '/');
          String content = Files.readString(file);
          files.add(new SourceFile(relative, content));
        } catch (Exception ignored) {
          // 单个文件读失败时跳过，不让整张地图失败。
        }
        return FileVisitResult.CONTINUE;
      }
    });
    files.sort(Comparator.comparing(SourceFile::relativePath));
    return files;
  }

  private static boolean isSource(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    for (String suffix : SOURCE_SUFFIXES) {
      if (lower.endsWith(suffix)) return true;
    }
    return false;
  }

  private static boolean inside(Path root, Path target) {
    try {
      return CanonicalPath.resolve(target).startsWith(root);
    } catch (Exception ignored) {
      return false;
    }
  }

  /** 每次都读文件内容计算指纹，不用修改时间和大小跳过。 */
  private static String fingerprint(List<SourceFile> files) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    for (SourceFile file : files) {
      digest.update(file.relativePath().getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0);
      digest.update(file.content().getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0);
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static RepoMapSnapshot build(List<SourceFile> files, RepoMapRankHint hint) {
    String detailed = render(files, true);
    if (TokenEstimator.estimateText(detailed) <= TOKEN_BUDGET) {
      return new RepoMapSnapshot(detailed, false, false);
    }
    List<SourceFile> ordered = rank(files, hint);
    boolean taskTrimmed = !hint.isEmpty() && !ordered.equals(files);
    String compact = render(ordered, false);
    String suffix = TRUNCATED_MARK + (taskTrimmed ? "\n" + TASK_TRIM_MARK : "");
    if (TokenEstimator.estimateText(compact) <= TOKEN_BUDGET) {
      return new RepoMapSnapshot(compact + "\n" + suffix, true, false, taskTrimmed);
    }
    String truncated = truncate(compact, TOKEN_BUDGET);
    return new RepoMapSnapshot(truncated + "\n" + suffix, true, false, taskTrimmed);
  }

  private static List<SourceFile> rank(List<SourceFile> files, RepoMapRankHint hint) {
    if (hint == null || hint.isEmpty()) return files;
    List<SourceFile> preferred = new ArrayList<>();
    List<SourceFile> rest = new ArrayList<>();
    for (SourceFile file : files) {
      if (preferred(file, hint)) preferred.add(file);
      else rest.add(file);
    }
    if (preferred.isEmpty()) return files;
    List<SourceFile> ordered = new ArrayList<>(preferred);
    ordered.addAll(rest);
    return ordered;
  }

  private static boolean preferred(SourceFile file, RepoMapRankHint hint) {
    String path = file.relativePath();
    String name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    String task = hint.taskText();
    if (!task.isBlank() && (task.contains(path) || task.contains(name))) return true;
    for (String edited : hint.editedRelativePaths()) {
      if (edited == null || edited.isBlank()) continue;
      String normalized = edited.replace('\\', '/');
      if (path.equals(normalized) || path.endsWith("/" + normalized) || name.equals(normalized)) return true;
    }
    if (task.isBlank()) return false;
    Matcher types = TYPE.matcher(file.content());
    while (types.find()) {
      if (task.contains(types.group(2))) return true;
    }
    Matcher other = OTHER_TYPE.matcher(file.content());
    while (other.find()) {
      if (task.contains(other.group(1))) return true;
    }
    return false;
  }

  private static String render(List<SourceFile> files, boolean includeMethods) {
    StringBuilder text = new StringBuilder();
    for (SourceFile file : files) {
      text.append(file.relativePath()).append('\n');
      if (file.relativePath().endsWith(".java")) {
        appendJava(text, file.content(), includeMethods);
      } else {
        appendOther(text, file.content());
      }
    }
    return text.toString().trim();
  }

  private static void appendJava(StringBuilder text, String content, boolean includeMethods) {
    Matcher pkg = PACKAGE.matcher(content);
    if (pkg.find()) text.append("  package ").append(pkg.group(1)).append('\n');
    Matcher types = TYPE.matcher(content);
    while (types.find()) {
      text.append("  ").append(types.group(1)).append(' ').append(types.group(2)).append('\n');
    }
    if (!includeMethods) return;
    Matcher methods = METHOD.matcher(content);
    while (methods.find()) {
      String name = methods.group(3);
      if (Set.of("if", "for", "while", "switch", "catch", "return").contains(name)) continue;
      text.append("  ")
          .append(methods.group(1)).append(' ')
          .append(methods.group(2).trim()).append(' ')
          .append(name).append('(')
          .append(simplifyParams(methods.group(4))).append(")\n");
    }
  }

  private static void appendOther(StringBuilder text, String content) {
    Matcher matcher = OTHER_TYPE.matcher(content);
    while (matcher.find()) {
      text.append("  ").append(matcher.group(1)).append('\n');
    }
  }

  private static String simplifyParams(String raw) {
    if (raw == null || raw.isBlank()) return "";
    List<String> types = new ArrayList<>();
    for (String part : raw.split(",")) {
      String item = part.trim().replaceAll("@\\w+(\\([^)]*\\))?\\s*", "");
      if (item.isBlank()) continue;
      String[] tokens = item.split("\\s+");
      types.add(tokens.length == 1 ? tokens[0] : tokens[tokens.length - 2]);
    }
    return String.join(", ", types);
  }

  private static String truncate(String content, int budget) {
    int low = 0;
    int high = content.length();
    while (low < high) {
      int mid = (low + high + 1) >>> 1;
      if (TokenEstimator.estimateText(content.substring(0, mid)) <= budget) low = mid;
      else high = mid - 1;
    }
    return content.substring(0, low).trim();
  }

  private record SourceFile(String relativePath, String content) {
  }

  private record CachedMap(String fingerprint, RepoMapRankHint hint, RepoMapSnapshot snapshot) {
  }
}
