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
 * 为执行工作区建立可查询、可失效的符号情报。
 *
 * <p>扫描范围与 {@link RepoMapService} 相同。忽略文件损坏时失败关闭，不生成看起来完整的情报。
 * 单个文件读失败时跳过该文件。不把整份情报注入提示词。
 */
public final class SymbolIndexService {
  public static final int MAX_HITS = 50;
  public static final String BUILDING_NOTICE = "正在建立符号情报";
  public static final String UNAVAILABLE_NOTICE =
      "情报暂不可用。下一步：继续用读文件和搜索，或缩小范围后重试。";

  private static final Set<String> SOURCE_SUFFIXES = Set.of(
      ".java", ".kt", ".kts", ".py", ".js", ".jsx", ".ts", ".tsx", ".go", ".rs", ".c", ".h", ".cc",
      ".cpp", ".hpp", ".cs", ".rb", ".php", ".swift", ".scala");
  private static final Pattern TYPE = Pattern.compile(
      "^\\s*(?:public|protected|private)?\\s*(?:static\\s+)?(?:final\\s+)?(?:abstract\\s+)?"
          + "(class|interface|enum|record)\\s+(\\w+)");
  private static final Pattern METHOD = Pattern.compile(
      "^\\s*(public|protected|private)\\s+(?:static\\s+)?(?:final\\s+)?(?:synchronized\\s+)?"
          + "(?:native\\s+)?(?:abstract\\s+)?([\\w.<>,\\[\\]?\\s]+?)\\s+(\\w+)\\s*\\(([^)]*)\\)");
  private static final Pattern OTHER_TYPE = Pattern.compile(
      "^\\s*(?:export\\s+)?(?:async\\s+)?(?:class|interface|type|struct|enum|fn|def|function)\\s+(\\w+)");
  private static final Pattern IMPLEMENTS = Pattern.compile(
      "\\b(?:implements|extends)\\s+([\\w.<>,\\s]+)");

  private final Map<Path, CachedIndex> cache = new ConcurrentHashMap<>();
  private final Set<Path> invalidated = ConcurrentHashMap.newKeySet();

  public SymbolIndexSnapshot snapshot(Path executionCwd) {
    if (executionCwd == null) return SymbolIndexSnapshot.failed(UNAVAILABLE_NOTICE);
    try {
      Path root = CanonicalPath.resolve(executionCwd);
      PathRuleService rules = PathRuleService.defaultFor(root);
      rules.reload(root);
      if (!rules.snapshot().valid()) {
        return SymbolIndexSnapshot.failed(UNAVAILABLE_NOTICE);
      }
      List<SourceFile> files = scan(root, rules);
      String fingerprint = fingerprint(files);
      CachedIndex cached = cache.get(root);
      if (cached != null && !invalidated.contains(root) && fingerprint.equals(cached.fingerprint())) {
        return cached.snapshot();
      }
      List<SymbolRecord> records = new ArrayList<>();
      for (SourceFile file : files) {
        records.addAll(extract(file));
      }
      records.sort(Comparator.comparing(SymbolRecord::path).thenComparingInt(SymbolRecord::line));
      SymbolIndexSnapshot built = new SymbolIndexSnapshot(records, false, "");
      cache.put(root, new CachedIndex(fingerprint, built, files));
      invalidated.remove(root);
      return built;
    } catch (Exception error) {
      return SymbolIndexSnapshot.failed(UNAVAILABLE_NOTICE);
    }
  }

  public void invalidate(Path executionCwd) {
    if (executionCwd == null) return;
    invalidated.add(CanonicalPath.resolve(executionCwd));
  }

  public boolean needsRebuild(Path executionCwd) {
    if (executionCwd == null) return false;
    Path root = CanonicalPath.resolve(executionCwd);
    return !cache.containsKey(root) || invalidated.contains(root);
  }

  public SymbolQueryResult findDefinition(Path cwd, String symbol, String scopePath) {
    SymbolIndexSnapshot snapshot = snapshot(cwd);
    if (snapshot.failed()) return SymbolQueryResult.failed(UNAVAILABLE_NOTICE);
    List<SymbolQueryHit> hits = new ArrayList<>();
    for (SymbolRecord record : snapshot.records()) {
      if (!record.name().equals(symbol)) continue;
      if (!inScope(record.path(), scopePath)) continue;
      hits.add(new SymbolQueryHit(record.name(), record.path(), record.line(),
          record.kind() == SymbolKind.TYPE ? "type" : "method", record.kind()));
    }
    return clip(hits);
  }

  public SymbolQueryResult findReferences(Path cwd, String symbol, String scopePath) {
    SymbolIndexSnapshot snapshot = snapshot(cwd);
    if (snapshot.failed()) return SymbolQueryResult.failed(UNAVAILABLE_NOTICE);
    CachedIndex cached = cache.get(CanonicalPath.resolve(cwd));
    if (cached == null) return SymbolQueryResult.failed(UNAVAILABLE_NOTICE);
    boolean javaOnlyMiss = true;
    List<SymbolQueryHit> hits = new ArrayList<>();
    Pattern word = Pattern.compile("\\b" + Pattern.quote(symbol) + "\\b");
    for (SourceFile file : cached.files()) {
      if (!inScope(file.relativePath(), scopePath)) continue;
      if (!file.relativePath().endsWith(".java")) continue;
      javaOnlyMiss = false;
      String[] lines = file.content().split("\n", -1);
      for (int i = 0; i < lines.length; i++) {
        String line = lines[i];
        if (!word.matcher(line).find()) continue;
        if (isDefinitionLine(file.relativePath(), i + 1, symbol, snapshot.records())) continue;
        hits.add(new SymbolQueryHit(symbol, file.relativePath(), i + 1, trim(line), null));
      }
    }
    if (hits.isEmpty() && javaOnlyMiss && hasNonJava(snapshot, scopePath)) {
      return SymbolQueryResult.unsupported(
          "当前语言尚未提供引用查找。", definitionHits(snapshot, symbol, scopePath));
    }
    return clip(hits);
  }

  public SymbolQueryResult findImplementations(Path cwd, String symbol, String scopePath) {
    SymbolIndexSnapshot snapshot = snapshot(cwd);
    if (snapshot.failed()) return SymbolQueryResult.failed(UNAVAILABLE_NOTICE);
    CachedIndex cached = cache.get(CanonicalPath.resolve(cwd));
    if (cached == null) return SymbolQueryResult.failed(UNAVAILABLE_NOTICE);
    boolean sawJava = false;
    List<SymbolQueryHit> hits = new ArrayList<>();
    for (SourceFile file : cached.files()) {
      if (!inScope(file.relativePath(), scopePath)) continue;
      if (!file.relativePath().endsWith(".java")) continue;
      sawJava = true;
      String[] lines = file.content().split("\n", -1);
      String currentType = "";
      for (int i = 0; i < lines.length; i++) {
        Matcher type = TYPE.matcher(lines[i]);
        if (type.find()) currentType = type.group(2);
        Matcher impl = IMPLEMENTS.matcher(lines[i]);
        if (!impl.find()) continue;
        if (!containsSymbol(impl.group(1), symbol)) continue;
        String name = currentType.isBlank() ? symbol : currentType;
        hits.add(new SymbolQueryHit(name, file.relativePath(), i + 1, trim(lines[i]), SymbolKind.TYPE));
      }
    }
    if (hits.isEmpty() && !sawJava && hasNonJava(snapshot, scopePath)) {
      return SymbolQueryResult.unsupported(
          "当前语言尚未提供实现查找。", definitionHits(snapshot, symbol, scopePath));
    }
    return clip(hits);
  }

  private static boolean hasNonJava(SymbolIndexSnapshot snapshot, String scopePath) {
    for (SymbolRecord record : snapshot.records()) {
      if (!inScope(record.path(), scopePath)) continue;
      if (!record.path().endsWith(".java")) return true;
    }
    return false;
  }

  private static List<SymbolQueryHit> definitionHits(
      SymbolIndexSnapshot snapshot, String symbol, String scopePath) {
    List<SymbolQueryHit> hits = new ArrayList<>();
    for (SymbolRecord record : snapshot.records()) {
      if (!record.name().equals(symbol) || !inScope(record.path(), scopePath)) continue;
      hits.add(new SymbolQueryHit(record.name(), record.path(), record.line(), "type", record.kind()));
    }
    return hits;
  }

  private static boolean isDefinitionLine(String path, int line, String symbol, List<SymbolRecord> records) {
    for (SymbolRecord record : records) {
      if (record.path().equals(path) && record.line() == line && record.name().equals(symbol)) {
        return true;
      }
    }
    return false;
  }

  private static boolean containsSymbol(String clause, String symbol) {
    for (String part : clause.split(",")) {
      String name = part.replaceAll("<.*>", "").trim();
      int space = name.indexOf(' ');
      if (space > 0) name = name.substring(0, space);
      if (symbol.equals(name)) return true;
    }
    return false;
  }

  private static SymbolQueryResult clip(List<SymbolQueryHit> hits) {
    if (hits.size() <= MAX_HITS) {
      return new SymbolQueryResult(hits, false, false, false, "");
    }
    return new SymbolQueryResult(hits.subList(0, MAX_HITS), true, false, false, "");
  }

  private static boolean inScope(String path, String scopePath) {
    if (scopePath == null || scopePath.isBlank() || ".".equals(scopePath)) return true;
    String scope = scopePath.replace('\\', '/');
    return path.equals(scope) || path.startsWith(scope.endsWith("/") ? scope : scope + "/");
  }

  private static List<SymbolRecord> extract(SourceFile file) {
    List<SymbolRecord> records = new ArrayList<>();
    String language = languageOf(file.relativePath());
    String[] lines = file.content().split("\n", -1);
    String owner = "";
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i];
      if ("java".equals(language)) {
        Matcher type = TYPE.matcher(line);
        if (type.find()) {
          owner = type.group(2);
          records.add(new SymbolRecord(owner, SymbolKind.TYPE, file.relativePath(), i + 1, "", language));
          continue;
        }
        Matcher method = METHOD.matcher(line);
        if (method.find()) {
          records.add(new SymbolRecord(method.group(3), SymbolKind.METHOD, file.relativePath(),
              i + 1, owner, language));
        }
        continue;
      }
      Matcher other = OTHER_TYPE.matcher(line);
      if (other.find()) {
        records.add(new SymbolRecord(other.group(1), SymbolKind.TYPE, file.relativePath(),
            i + 1, "", language));
      }
    }
    return records;
  }

  private static String languageOf(String path) {
    int dot = path.lastIndexOf('.');
    if (dot < 0) return "";
    return path.substring(dot + 1).toLowerCase(Locale.ROOT);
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
          files.add(new SourceFile(relative, Files.readString(file)));
        } catch (Exception ignored) {
          // 单个文件读失败时跳过，不让整份情报失败。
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

  private static String trim(String line) {
    String text = line == null ? "" : line.trim();
    return text.length() <= 240 ? text : text.substring(0, 240);
  }

  private record SourceFile(String relativePath, String content) {
  }

  private record CachedIndex(String fingerprint, SymbolIndexSnapshot snapshot, List<SourceFile> files) {
  }
}
