package com.agentcode.tool;

import java.util.ArrayList;
import java.util.List;

/**
 * 保存本轮测试结果和最近一次测试结果。
 *
 * <p>本轮数组给无头 JSON 使用；最近一次跨轮保留，直到下一次测试命令覆盖。
 */
public final class TestRunStore {
  static final int MAX_SUMMARY_LINES = 40;

  private final List<TestRunResult> thisTurn = new ArrayList<>();
  private TestRunResult latest;

  public synchronized void beginTurn() {
    thisTurn.clear();
  }

  public synchronized void record(TestRunResult result) {
    if (result == null) return;
    thisTurn.add(result);
    latest = result;
  }

  public synchronized List<TestRunResult> thisTurn() {
    return List.copyOf(thisTurn);
  }

  public synchronized TestRunResult latest() {
    return latest;
  }

  public synchronized int thisTurnCount() {
    return thisTurn.size();
  }

  /** 通过时写固定结论；失败时截取关键失败行，默认不超过 40 行。 */
  public static String summarize(boolean passed, String output) {
    if (passed) return "测试通过";
    String text = output == null ? "" : output;
    List<String> lines = text.lines().toList();
    List<String> key = new ArrayList<>();
    for (String line : lines) {
      if (isFailureLine(line)) key.add(line);
    }
    List<String> chosen = key.isEmpty() ? lines : key;
    if (chosen.size() > MAX_SUMMARY_LINES) {
      chosen = chosen.subList(0, MAX_SUMMARY_LINES);
    }
    if (chosen.isEmpty()) return "测试失败";
    return String.join("\n", chosen);
  }

  private static boolean isFailureLine(String line) {
    if (line == null || line.isBlank()) return false;
    String lower = line.toLowerCase();
    return lower.contains("fail")
        || lower.contains("error")
        || lower.contains("exception")
        || lower.contains("assertion")
        || lower.contains("tests run:");
  }
}
