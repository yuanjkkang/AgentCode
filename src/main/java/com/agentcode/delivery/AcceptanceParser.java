package com.agentcode.delivery;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从已确认产品设计里读出验收场景。
 *
 * <p>优先解析“验收场景”标题下的编号列表。解析不到任何一条时，调用方不得进入验收。
 */
public final class AcceptanceParser {
  private static final Pattern HEADING = Pattern.compile("(?m)^#+\\s*.*验收场景.*$");
  private static final Pattern ITEM = Pattern.compile("(?m)^\\s*(\\d+)\\.\\s+(.+)$");

  private AcceptanceParser() {
  }

  public static List<AcceptanceItem> parse(String markdown) {
    if (markdown == null || markdown.isBlank()) return List.of();
    Matcher heading = HEADING.matcher(markdown);
    String body = markdown;
    if (heading.find()) {
      body = markdown.substring(heading.end());
      int next = indexOfNextHeading(body);
      if (next >= 0) body = body.substring(0, next);
    }
    List<AcceptanceItem> items = new ArrayList<>();
    Matcher item = ITEM.matcher(body);
    while (item.find()) {
      items.add(new AcceptanceItem(Integer.parseInt(item.group(1)), item.group(2).trim(), ""));
    }
    return List.copyOf(items);
  }

  private static int indexOfNextHeading(String body) {
    Matcher next = Pattern.compile("(?m)^#+\\s+").matcher(body);
    return next.find() ? next.start() : -1;
  }
}
