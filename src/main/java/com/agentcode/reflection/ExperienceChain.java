package com.agentcode.reflection;

import java.util.ArrayList;
import java.util.List;

/** 一轮已完成任务的经验链。空栏写“无”，不留空白。 */
public record ExperienceChain(
    List<Injected> injected,
    List<Citation> citations,
    List<CountChange> countChanges,
    boolean reflected,
    boolean citedAny
) {
  public ExperienceChain {
    injected = injected == null ? List.of() : List.copyOf(injected);
    citations = citations == null ? List.of() : List.copyOf(citations);
    countChanges = countChanges == null ? List.of() : List.copyOf(countChanges);
  }

  public static ExperienceChain empty() {
    return new ExperienceChain(List.of(), List.of(), List.of(), false, false);
  }

  /** 固定栏目：注入、引用、计数变化。 */
  public String format() {
    StringBuilder text = new StringBuilder();
    text.append("注入：\n");
    if (injected.isEmpty()) {
      text.append("无\n");
    } else {
      for (Injected item : injected) {
        text.append("- [bullet:").append(item.bulletId()).append("] ").append(item.title()).append('\n');
      }
    }
    text.append("引用：\n");
    if (citations.isEmpty()) {
      text.append(injected.isEmpty() ? "无\n" : "无\n未引用\n");
    } else {
      for (Citation item : citations) {
        text.append("- [bullet:").append(item.bulletId()).append(']');
        if (item.uninjected()) text.append(" 引用了未注入条目");
        text.append('\n');
      }
    }
    text.append("计数变化：\n");
    if (!reflected || countChanges.isEmpty()) {
      text.append("无\n本轮未改计数\n");
    } else {
      for (CountChange item : countChanges) {
        text.append("- [bullet:").append(item.bulletId()).append("] ")
            .append(item.direction())
            .append(" helpful=").append(item.helpful())
            .append(" harmful=").append(item.harmful())
            .append('\n');
      }
    }
    return text.toString().trim();
  }

  public record Injected(String bulletId, String title) {
  }

  public record Citation(String bulletId, boolean uninjected) {
  }

  public record CountChange(String bulletId, String direction, int helpful, int harmful) {
  }

  /** 落盘结构。缺字段按空链处理。 */
  public static final class Data {
    public List<Injected> injected = new ArrayList<>();
    public List<Citation> citations = new ArrayList<>();
    public List<CountChange> countChanges = new ArrayList<>();
    public boolean reflected;
    public boolean citedAny;

    public ExperienceChain toChain() {
      return new ExperienceChain(injected, citations, countChanges, reflected, citedAny);
    }

    public static Data from(ExperienceChain chain) {
      Data data = new Data();
      if (chain == null) return data;
      data.injected = new ArrayList<>(chain.injected());
      data.citations = new ArrayList<>(chain.citations());
      data.countChanges = new ArrayList<>(chain.countChanges());
      data.reflected = chain.reflected();
      data.citedAny = chain.citedAny();
      return data;
    }
  }
}
