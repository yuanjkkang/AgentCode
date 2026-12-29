package com.agentcode.session;

import com.agentcode.fs.WorkspaceRelativePath;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 核对本轮最终助手文本里的仓库路径。对不上仍然有效证据的路径标成未知。
 *
 * <p>缺证据不把本轮改成失败。没有未知路径时不追加补记。
 */
public final class EvidenceChecker {
  private static final Pattern PATH = Pattern.compile(
      "(?:(?<![\\w])[A-Za-z]:(?=[/\\\\]))?[/\\\\]?(?:[\\w.-]+[/\\\\])*[\\w.-]+\\.(?:swift|scala|java|kts|jsx|tsx|cpp|hpp|php|txt|kt|py|js|ts|go|rs|cc|cs|rb|md|c|h)"
          // 扩展名必须完整，并排除 Foo.h() 这类方法调用。
          + "(?![\\w(])(?!\\.\\w)");
  private static final Pattern URL = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://[^\\s<>\"'`|)\\]\\u3000-\\u303f\\uff00-\\uffef]+");
  private static final Pattern LINE_SUFFIX = Pattern.compile(":(\\d{1,7})(?!\\d)");

  /** 文本中的一处路径候选。{@code line} 为 0 表示没有行号；{@code end} 包含行号部分。 */
  public record PathCandidate(String path, int line, int start, int end) {
  }
  public static final String UNKNOWN_HEADER = "未知路径：";
  public static final String UNKNOWN_NEXT = "下一步：先读这些路径，或指定路径让我继续读。";

  private EvidenceChecker() {
  }

  public static boolean shouldCheck(String text, CheckContext context) {
    if (context == null) return false;
    if (context.dailyWriteOnly()) return false;
    if (context.answerTurn() || context.deliveryActive()) return true;
    String body = text == null ? "" : text;
    if (containsJudgement(body)) return true;
    return context.usedReadingTools() && PATH.matcher(maskUrls(body)).find();
  }

  public static String apply(String text, EvidenceLedger ledger, Path cwd, CheckContext context) {
    String body = text == null ? "" : text;
    if (ledger == null || !shouldCheck(body, context)) return body;
    List<String> unknown = new ArrayList<>();
    for (String raw : extractPaths(body, ledger)) {
      String path = WorkspaceRelativePath.normalize(cwd, raw);
      if (path.isEmpty()) {
        // 工作区外的路径不能作为本仓库依据，按原文标成未知。
        if (!unknown.contains(raw)) unknown.add(raw);
        continue;
      }
      if (ledger.hasWriteEvidence(cwd, path) && context != null && context.dailyWriteOnly()) continue;
      if (ledger.hasBehaviorEvidence(cwd, path)) continue;
      if (ledger.hasWriteEvidence(cwd, path) && !containsJudgement(body)) continue;
      if (ledger.hasOnlySearchEvidence(cwd, path) && mentionedAsLookHereOrUnknown(body, raw)) continue;
      if (!unknown.contains(path)) unknown.add(path);
    }
    if (unknown.isEmpty()) return body;
    StringBuilder out = new StringBuilder(body.trim());
    out.append("\n\n").append(UNKNOWN_HEADER);
    for (String path : unknown) {
      out.append("\n- ").append(path);
    }
    out.append("\n").append(UNKNOWN_NEXT);
    return out.toString();
  }

  /** 抽出回答里的原文写法，归一留给调用方，便于回查原文所在行。 */
  static List<String> extractPaths(String text, EvidenceLedger ledger) {
    Set<String> paths = new LinkedHashSet<>();
    if (text == null || text.isBlank()) return List.of();
    for (PathCandidate candidate : findPathCandidates(text)) paths.add(candidate.path());
    if (ledger != null) {
      for (String token : text.split("[\\s,;，。、：]+")) {
        String cleaned = token.replace("`", "").replace("\"", "");
        if (!paths.contains(cleaned) && ledger.knowsPath(cleaned)) paths.add(cleaned);
      }
    }
    return List.copyOf(paths);
  }

  /** 按出现顺序找出路径候选。证据核对和界面链接化共用同一套识别规则。 */
  public static List<PathCandidate> findPathCandidates(String text) {
    if (text == null || text.isBlank()) return List.of();
    String masked = maskUrls(text);
    List<PathCandidate> found = new ArrayList<>();
    Matcher matcher = PATH.matcher(masked);
    Matcher suffix = LINE_SUFFIX.matcher(masked);
    while (matcher.find()) {
      int end = matcher.end();
      int line = 0;
      if (suffix.region(end, masked.length()).lookingAt()) {
        line = Integer.parseInt(suffix.group(1));
        end = suffix.end();
      }
      found.add(new PathCandidate(matcher.group(), line, matcher.start(), end));
    }
    return found;
  }

  /** 用等长空白盖住网址，保持后续偏移不变。 */
  private static String maskUrls(String text) {
    if (!text.contains("://")) return text;
    return URL.matcher(text).replaceAll(match -> " ".repeat(match.end() - match.start()));
  }

  private static boolean containsJudgement(String text) {
    return text.contains("结论") || text.contains("依据") || text.contains("未知") || text.contains("下一步");
  }

  private static boolean mentionedAsLookHereOrUnknown(String text, String path) {
    int at = text.indexOf(path);
    if (at < 0) return false;
    int lineStart = text.lastIndexOf('\n', at) + 1;
    int lineEnd = text.indexOf('\n', at);
    if (lineEnd < 0) lineEnd = text.length();
    String line = text.substring(lineStart, lineEnd);
    if (line.contains("先看这里")) return true;
    return unknownSectionListsPath(text, path);
  }

  /** 只有“未知”段真正列出该路径时，才不再重复标未知。“未知：无”不算。 */
  private static boolean unknownSectionListsPath(String text, String path) {
    int start = text.indexOf("未知");
    if (start < 0) return false;
    int end = text.length();
    int next = text.indexOf("下一步", start + 2);
    if (next >= 0) end = next;
    String section = text.substring(start, end);
    return section.contains(path);
  }

}
