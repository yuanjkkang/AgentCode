package com.agentcode.tui;

import com.agentcode.render.TerminalMarkdownRenderer;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TUI 的 Markdown 排版入口，实际排版交给 {@link TerminalMarkdownRenderer}。
 *
 * <p>流式输出时整份会话记录会反复重绘，这里缓存最近的结果，避免重复解析历史回答。
 */
public class MarkdownRenderer {
  private static final int CACHE_SIZE = 256;
  private static final Map<Key, String> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
    @Override
    protected boolean removeEldestEntry(Map.Entry<Key, String> eldest) {
      return size() > CACHE_SIZE;
    }
  };

  private record Key(String input, int width) {
  }

  private MarkdownRenderer() {}

  public static String render(String input) {
    return render(input, TerminalMarkdownRenderer.DEFAULT_WIDTH);
  }

  public static String render(String input, int width) {
    if (input == null || input.isBlank()) return input == null ? "" : input;
    var key = new Key(input, width);
    synchronized (CACHE) {
      String cached = CACHE.get(key);
      if (cached != null) return cached;
    }
    String rendered = TerminalMarkdownRenderer.render(input, width, true);
    synchronized (CACHE) {
      CACHE.put(key, rendered);
    }
    return rendered;
  }
}
