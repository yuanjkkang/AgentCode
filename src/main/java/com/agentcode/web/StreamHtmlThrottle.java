package com.agentcode.web;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * 按固定间隔把一段流式文本渲染成 HTML。所有输出都在同一把锁内发出，
 * 保证补发的内容不会排到清空之后。
 */
final class StreamHtmlThrottle {
  static final long INTERVAL_MILLIS = 150;
  static final int MAX_CHARS = 50_000;
  private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(runnable -> {
    Thread thread = new Thread(runnable, "agentcode-stream-render");
    thread.setDaemon(true);
    return thread;
  });

  private final BiConsumer<String, String> sink;
  private final StringBuilder text = new StringBuilder();
  private long lastRender;
  private ScheduledFuture<?> pending;
  private long generation;

  /** {@code sink} 接收增量和可为空的 HTML。 */
  StreamHtmlThrottle(BiConsumer<String, String> sink) {
    this.sink = sink;
  }

  synchronized void append(String delta) {
    if (delta == null || delta.isEmpty()) return;
    text.append(delta);
    if (text.length() > MAX_CHARS) {
      cancelPending();
      sink.accept(delta, null);
      return;
    }
    long wait = INTERVAL_MILLIS - (System.currentTimeMillis() - lastRender);
    if (wait <= 0) {
      cancelPending();
      sink.accept(delta, renderNow());
      return;
    }
    sink.accept(delta, null);
    if (pending == null) {
      long generation = this.generation;
      pending = TIMER.schedule(() -> flush(generation), wait, TimeUnit.MILLISECONDS);
    }
  }

  private synchronized void flush(long expected) {
    if (expected != generation || text.isEmpty()) return;
    pending = null;
    sink.accept("", renderNow());
  }

  private String renderNow() {
    lastRender = System.currentTimeMillis();
    return MarkdownService.render(text.toString());
  }

  synchronized void reset() {
    cancelPending();
    text.setLength(0);
    lastRender = 0;
  }

  private void cancelPending() {
    generation++;
    if (pending != null) pending.cancel(false);
    pending = null;
  }
}
