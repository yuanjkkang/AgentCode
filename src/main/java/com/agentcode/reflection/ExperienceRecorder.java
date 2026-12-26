package com.agentcode.reflection;

import com.agentcode.instructions.SystemPromptAssembler;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 记录当前会话最近一轮的注入、引用和计数变化。
 *
 * <p>本轮进行中查看时返回上一轮已完成记录。无头路径不注入本记录器。
 */
public final class ExperienceRecorder {
  private static final Pattern BULLET_CITE = Pattern.compile("\\[bullet:([a-zA-Z0-9_-]+)\\]");

  private final String sessionId;
  private final ExperienceChainStore store;
  private final Map<String, ExperienceChain.Injected> injected = new LinkedHashMap<>();
  private final Set<String> cited = new LinkedHashSet<>();
  private boolean turnOpen;
  private ExperienceChain lastCompleted;

  public ExperienceRecorder(String sessionId, ExperienceChainStore store) {
    this.sessionId = sessionId;
    this.store = store;
    this.lastCompleted = store == null ? null : store.read(sessionId);
  }

  public synchronized void beginTurn() {
    injected.clear();
    cited.clear();
    turnOpen = true;
  }

  public synchronized void recordInjected(List<SystemPromptAssembler.InjectedBullet> bullets) {
    if (!turnOpen || bullets == null) return;
    for (SystemPromptAssembler.InjectedBullet bullet : bullets) {
      if (bullet == null || bullet.bulletId() == null || bullet.bulletId().isBlank()) continue;
      injected.putIfAbsent(bullet.bulletId(),
          new ExperienceChain.Injected(bullet.bulletId(), bullet.title() == null ? "" : bullet.title()));
    }
  }

  public synchronized void recordAssistantText(String text) {
    if (!turnOpen || text == null || text.isBlank()) return;
    Matcher matcher = BULLET_CITE.matcher(text);
    while (matcher.find()) {
      cited.add(matcher.group(1));
    }
  }

  public synchronized void completeTurn(ReflectionService.ReflectionTurnResult reflection) {
    List<ExperienceChain.Citation> citations = new ArrayList<>();
    for (String id : cited) {
      citations.add(new ExperienceChain.Citation(id, !injected.containsKey(id)));
    }
    boolean reflected = reflection != null && reflection.reflected();
    List<ExperienceChain.CountChange> changes = reflection == null
        ? List.of()
        : reflection.countChanges();
    lastCompleted = new ExperienceChain(
        new ArrayList<>(injected.values()), citations, changes, reflected, !cited.isEmpty());
    turnOpen = false;
    if (store != null) store.write(sessionId, lastCompleted);
  }

  public synchronized boolean turnOpen() {
    return turnOpen;
  }

  public synchronized ExperienceChain lastCompleted() {
    return lastCompleted;
  }

  /** 查看最近一轮已完成经验链。本轮未结束时标明尚未结束。 */
  public synchronized String view(boolean turnInProgress) {
    if (lastCompleted == null) {
      return turnInProgress
          ? "本轮尚未结束。还没有可查看的记录。请先完成一轮任务。"
          : "还没有可查看的记录。请先完成一轮任务。";
    }
    String body = lastCompleted.format();
    if (turnInProgress || turnOpen) {
      return "本轮尚未结束。以下是上一轮已完成记录。\n" + body;
    }
    return body;
  }
}
