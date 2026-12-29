package com.agentcode.evaluation;

import java.time.Instant;
import java.util.List;

/** 采集一个会话的每轮统计并落盘。只由循环线程调用。 */
public final class TurnMetricsRecorder {
  private final TurnMetricsStore store;
  private final String sessionId;
  private volatile TurnMetrics latest;
  private String turnId;
  private String effort;
  private long startedAt;
  private int modelCalls;
  private long modelMillis;
  private long toolMillis;
  private long waitMillis;
  private long input;
  private long output;
  private long cached;
  private boolean usageAvailable;

  public TurnMetricsRecorder(TurnMetricsStore store, String sessionId) {
    this.store = store;
    this.sessionId = sessionId;
  }

  public void begin(String turnId, String effort) {
    this.turnId = turnId;
    this.effort = effort;
    startedAt = System.currentTimeMillis();
    modelCalls = 0;
    modelMillis = toolMillis = waitMillis = input = output = cached = 0;
    usageAvailable = false;
  }

  public void setEffort(String effort) {
    this.effort = effort;
  }

  public void recordModelCall(long millis) {
    modelCalls++;
    modelMillis += Math.max(0, millis);
  }

  /** {@code millis} 含其中等待确认的 {@code waited}，这里扣除。 */
  public void recordTool(long millis, long waited) {
    long wait = Math.max(0, Math.min(millis, waited));
    toolMillis += Math.max(0, millis - wait);
    waitMillis += wait;
  }

  public void recordWait(long millis) {
    waitMillis += Math.max(0, millis);
  }

  public void recordUsage(int inputTokens, int outputTokens, int totalTokens, int cacheRead, String source) {
    if ("unknown".equals(source) || (totalTokens <= 0 && inputTokens + outputTokens <= 0)) return;
    usageAvailable = true;
    input += inputTokens;
    output += outputTokens;
    cached += cacheRead;
  }

  public void finish(String lastAssistant, int exploreModelCalls) {
    if (turnId == null || modelCalls == 0) return;
    TurnMetrics metrics = new TurnMetrics(turnId, Instant.now().toString(), TurnMetrics.anchorOf(lastAssistant),
        System.currentTimeMillis() - startedAt, modelCalls, modelMillis, toolMillis, waitMillis,
        exploreModelCalls, input, output, cached, usageAvailable, effort);
    turnId = null;
    latest = metrics;
    if (store != null) store.append(sessionId, metrics);
  }

  /** 本进程内最近完成的一轮。 */
  public TurnMetrics latest() {
    return latest;
  }

  /** {@code /status} 使用的说明，包含以前保存的统计。 */
  public String statusLine() {
    TurnMetrics metrics = latest;
    if (metrics == null && store != null) {
      List<TurnMetrics> saved = store.read(sessionId);
      if (!saved.isEmpty()) metrics = saved.getLast();
    }
    return metrics == null ? "" : "最近一轮：" + metrics.display();
  }
}
