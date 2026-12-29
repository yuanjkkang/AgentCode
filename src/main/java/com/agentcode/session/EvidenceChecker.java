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
      "(?:(?<![\\w])[A-Za-z]:(?=[/\\\\]))?[/\\\\]?(?:[\\w.-]+[/\\\\])*[\\w.-]+\\.(?:java|kt|kts|py|js|jsx|ts|tsx|go|rs|c|h|cc|cpp|hpp|cs|rb|php|swift|scala|txt|md)");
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
    return context.usedReadingTools() && PATH.matcher(body).find();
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
    Matcher matcher = PATH.matcher(text);
    while (matcher.find()) {
      paths.add(matcher.group());
    }
    if (ledger != null) {
      for (String token : text.split("[\\s,;，。、：]+")) {
        String cleaned = token.replace("`", "").replace("\"", "");
        if (!paths.contains(cleaned) && ledger.knowsPath(cleaned)) paths.add(cleaned);
      }
    }
    return List.copyOf(paths);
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
