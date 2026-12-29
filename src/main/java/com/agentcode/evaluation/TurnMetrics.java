package com.agentcode.evaluation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 一轮的耗时与用量。{@code anchor} 是本轮最后一条助手消息的摘要，用来对应界面上的轮次。 */
public record TurnMetrics(
    String turnId,
    String endedAt,
    String anchor,
    long totalMillis,
    int modelCalls,
    long modelMillis,
    long toolMillis,
    long waitMillis,
    int exploreModelCalls,
    long inputTokens,
    long outputTokens,
    long cacheReadTokens,
    boolean usageAvailable,
    String effort
) {
  public static String anchorOf(String content) {
    if (content == null || content.isBlank()) return "";
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.strip().getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest, 0, 12);
    } catch (Exception impossible) {
      return "";
    }
  }

  /** 从后往前把统计对应到消息下标。{@code contents} 中非助手消息传 null。 */
  public static Map<Integer, TurnMetrics> match(List<String> contents, List<TurnMetrics> metrics) {
    Map<Integer, TurnMetrics> matched = new HashMap<>();
    if (metrics.isEmpty()) return matched;
    String[] anchors = new String[contents.size()];
    for (int i = 0; i < anchors.length; i++) anchors[i] = anchorOf(contents.get(i));
    int limit = anchors.length - 1;
    for (int m = metrics.size() - 1; m >= 0; m--) {
      String anchor = metrics.get(m).anchor();
      if (anchor == null || anchor.isEmpty()) continue;
      for (int i = limit; i >= 0; i--) {
        if (anchor.equals(anchors[i])) {
          matched.put(i, metrics.get(m));
          limit = i - 1;
          break;
        }
      }
    }
    return matched;
  }

  /** 各端共用的一行文案。 */
  public String display() {
    StringBuilder out = new StringBuilder();
    out.append("总耗时 ").append(seconds(totalMillis))
        .append(" · 模型 ").append(modelCalls).append(" 次 ").append(seconds(modelMillis))
        .append(" · 工具 ").append(seconds(toolMillis));
    if (waitMillis >= 100) out.append(" · 等待确认 ").append(seconds(waitMillis));
    if (exploreModelCalls > 0) out.append(" · 探索请求 ").append(exploreModelCalls).append(" 次");
    if (usageAvailable) {
      out.append(" · 输入 ").append(inputTokens).append(" / 输出 ").append(outputTokens)
          .append(" / 缓存命中 ").append(cacheReadTokens);
    } else {
      out.append(" · 用量未提供");
    }
    out.append(" · 推理强度 ").append(effort == null || effort.isBlank() ? "default" : effort);
    return out.toString();
  }

  private static String seconds(long millis) {
    return String.format(Locale.ROOT, "%.1fs", millis / 1000.0);
  }
}
