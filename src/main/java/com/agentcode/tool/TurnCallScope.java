package com.agentcode.tool;

import com.agentcode.config.EffortFallbackState;
import com.agentcode.config.ReasoningEffort;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 主循环与本轮探索子循环共享的调用状态。可被多个工作线程同时使用。
 * 提示先入队，由主循环线程取出转发，避免子线程直接回调界面。
 */
public final class TurnCallScope {
  private final ReasoningEffort effort;
  private final EffortFallbackState fallback;
  private final Queue<String> notices = new ConcurrentLinkedQueue<>();
  private final AtomicInteger nestedModelCalls = new AtomicInteger();

  public TurnCallScope(ReasoningEffort effort, EffortFallbackState fallback) {
    this.effort = effort == null ? ReasoningEffort.DEFAULT : effort;
    this.fallback = fallback == null ? new EffortFallbackState() : fallback;
  }

  public ReasoningEffort effort() {
    return effort;
  }

  public EffortFallbackState fallback() {
    return fallback;
  }

  public void notice(String text) {
    if (text != null && !text.isBlank()) notices.add(text);
  }

  public void drainNotices(Consumer<String> sink) {
    String text;
    while ((text = notices.poll()) != null) sink.accept(text);
  }

  public void countNestedModelCall() {
    nestedModelCalls.incrementAndGet();
  }

  public int nestedModelCalls() {
    return nestedModelCalls.get();
  }
}
