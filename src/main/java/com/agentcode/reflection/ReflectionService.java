package com.agentcode.reflection;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.curator.Curator;
import com.agentcode.curator.Curator.BulletDelta;
import com.agentcode.memory.MemoryEntry;
import com.agentcode.memory.MemoryManager;
import com.agentcode.memory.MemoryType;
import com.agentcode.model.ModelAdapter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ReflectionService {

  private static final Pattern BULLET_CITE = Pattern.compile("\\[bullet:([a-zA-Z0-9_-]+)\\]");

  private static final String REFLECTION_SYSTEM_PROMPT = """
      You are a post-turn analyst for an AI coding agent. Review the turn below and extract lessons.

      Output in this EXACT Markdown structure:

      ### What Went Wrong
      [Describe specific failures, errors, or suboptimal outcomes. If nothing went wrong, write "Nothing."]

      ### Root Cause
      [The underlying reason. Was it a misunderstanding of the task? A bad tool choice? Missing context?]

      ### What Should Have Been Done Differently
      [The correct approach that would have avoided the problem.]

      ### Reusable Lesson
      [A concise, general rule that could help in future similar situations. 1-3 sentences.]

      ### Bullet Tags
      For each bullet listed above as "Cited bullets" or "Available bullets from prompt context", tag it when relevant:
      [bullet:<id>]: helpful
      [bullet:<id>]: harmful
      Write "None." only if none of those bullets were relevant to the turn.

      Rules:
      - Be CONCISE. Focus on the most impactful lesson.
      - Write "Nothing." for sections with no content.
      - Output TEXT ONLY. Do NOT use tool calls. Do NOT output XML tags.
      - Frame the reusable lesson so it applies to similar future tasks, not just this one.
      - Tag a bullet as harmful if following it contributed to the error; helpful if it guided correct behavior.
      """;

  private ReflectionService() {}

  public static Optional<MemoryEntry> reflectIfNeeded(
      List<ChatMessage> messages, ModelAdapter model, Path cwd) {
    return reflectIfNeeded(messages, model, cwd, 0);
  }

  public static Optional<MemoryEntry> reflectIfNeeded(
      List<ChatMessage> messages, ModelAdapter model, Path cwd, int turnStartIndex) {
    return reflectIfNeeded(messages, model, cwd, turnStartIndex, null);
  }

  /** 提供 session id 时，把 Web/会话级反思与项目级经验分开存储。 */
  public static Optional<MemoryEntry> reflectIfNeeded(
      List<ChatMessage> messages, ModelAdapter model, Path cwd, int turnStartIndex, String sessionId) {
    return reflectTurn(messages, model, cwd, turnStartIndex, sessionId).entry();
  }

  /**
   * 回合后反思，并返回本轮实际改动的 helpful / harmful。
   * 旧的 {@link #reflectIfNeeded} 继续只返回反思条目。
   */
  public static ReflectionTurnResult reflectTurn(
      List<ChatMessage> messages, ModelAdapter model, Path cwd, int turnStartIndex, String sessionId) {

    if (model == null || messages == null || messages.isEmpty()) return ReflectionTurnResult.none();

    ReflectionTrigger trigger = detectTrigger(messages, turnStartIndex);
    if (trigger == ReflectionTrigger.NONE) return ReflectionTurnResult.none();

    Set<String> citedBullets = extractCitations(messages);
    Set<String> promptBullets = extractPromptBullets(messages);

    String reflection = generateReflection(model, messages, trigger, citedBullets, promptBullets);
    if (reflection == null || reflection.isBlank()) return ReflectionTurnResult.none();

    // 按项目存储：反思和要点放在 <project>/.agentcode/
    // 普通记忆仍放在 ~/.agentcode/memory/
    Path projectRoot = cwd != null ? cwd.resolve(".agentcode") : RuntimeConfig.homeDir();
    Path scopeRoot = sessionId == null || sessionId.isBlank()
        ? projectRoot
        : projectRoot.resolve("sessions").resolve(sessionId);
    MemoryManager reflectionMemory = new MemoryManager(sessionId == null || sessionId.isBlank()
        ? projectRoot.resolve("reflections") : projectRoot.resolve("reflections").resolve("sessions").resolve(sessionId));
    MemoryManager bulletMemory = new MemoryManager(sessionId == null || sessionId.isBlank()
        ? projectRoot.resolve("bullets") : projectRoot.resolve("bullets").resolve("sessions").resolve(sessionId));
    ReflectionSummaryService summaryService = new ReflectionSummaryService(
        sessionId == null || sessionId.isBlank() ? projectRoot.resolve("reflection-summaries")
            : scopeRoot.resolve("reflection-summaries"));

    MemoryEntry entry = reflectionMemory.save(
        MemoryType.FEEDBACK,
        buildReflectionTitle(trigger),
        cwd,
        List.of("reflection", "auto"),
        reflection);

    String lesson = extractReusableLesson(reflection);
    if (shouldWriteBullet(trigger, lesson, reflection)) {
      try {
        Curator curator = new Curator(bulletMemory);
        String bulletId = "ref-" + UUID.randomUUID().toString().substring(0, 6);
        String title = lesson.length() > 60 ? lesson.substring(0, 57) + "..." : lesson;
        String section = sectionForTrigger(trigger);
        MemoryEntry bullet = curator.applyAddAndReturn(cwd,
            new BulletDelta.Add(
                bulletId, title, lesson, section, buildBulletTags(trigger, lesson, reflection)));
        summaryService.update(bullet, entry, trigger, reflection);
      } catch (Exception ignored) {
        // curator 是尽力而为；反思已经保存
      }
    }

    Map<String, String> bulletTags = parseBulletTags(reflection);
    if (bulletTags.isEmpty() && citedBullets.size() == 1) {
      // 回退：仅当只引用了一条要点时，才根据触发原因推断
      String id = citedBullets.iterator().next();
      String tag = (trigger == ReflectionTrigger.TOOL_ERROR
          || trigger == ReflectionTrigger.USER_DISSATISFACTION) ? "harmful" : "helpful";
      bulletTags = Map.of(id, tag);
    }
    List<ExperienceChain.CountChange> changes = applyBulletTagsAndCollect(bulletMemory, bulletTags);
    // 如果引用了多条要点但模型没有标注，就跳过，猜测风险太高

    return new ReflectionTurnResult(true, Optional.of(entry), changes);
  }

  /** 本轮反思结果。未触发时 reflected 为 false，计数变化为空。 */
  public record ReflectionTurnResult(
      boolean reflected,
      Optional<MemoryEntry> entry,
      List<ExperienceChain.CountChange> countChanges
  ) {
    public ReflectionTurnResult {
      entry = entry == null ? Optional.empty() : entry;
      countChanges = countChanges == null ? List.of() : List.copyOf(countChanges);
    }

    public static ReflectionTurnResult none() {
      return new ReflectionTurnResult(false, Optional.empty(), List.of());
    }
  }

  public enum ReflectionTrigger {
    TOOL_ERROR, MAX_STEPS, CANCELLED, USER_DISSATISFACTION, NONE
  }

  public static ReflectionTrigger detectTrigger(List<ChatMessage> messages) {
    return detectTrigger(messages, 0);
  }

  public static ReflectionTrigger detectTrigger(List<ChatMessage> messages, int turnStartIndex) {
    int start = Math.max(0, Math.min(turnStartIndex, messages.size()));
    boolean hasToolError = messages.stream()
        .skip(start)
        .filter(m -> m instanceof ChatMessage.ToolResultMessage)
        .map(m -> (ChatMessage.ToolResultMessage) m)
        .anyMatch(ChatMessage.ToolResultMessage::isError);
    if (hasToolError) return ReflectionTrigger.TOOL_ERROR;

    ChatMessage last = messages.getLast();
    if (last instanceof ChatMessage.AssistantMessage am
        && am.content() != null
        && (am.content().contains("Reached maximum tool step limit")
            || am.content().contains("本轮达到步数上限"))) {
      return ReflectionTrigger.MAX_STEPS;
    }

    int userMsgEnd = turnStartIndex > 0 ? turnStartIndex : messages.size();
    for (int i = userMsgEnd - 1; i >= 0; i--) {
      ChatMessage msg = messages.get(i);
      if (msg instanceof ChatMessage.UserMessage um) {
        String lower = um.content().toLowerCase();
        if (lower.contains("wrong") || lower.contains("incorrect")
            || lower.contains("not what i") || lower.contains("doesn't work")
            || lower.contains("try again") || lower.contains("failed")) {
          return ReflectionTrigger.USER_DISSATISFACTION;
        }
        break;
      }
    }

    return ReflectionTrigger.NONE;
  }

  private static String generateReflection(
      ModelAdapter model, List<ChatMessage> messages, ReflectionTrigger trigger,
      Set<String> citedBullets, Set<String> promptBullets) {

    List<ChatMessage> request = List.of(
        new ChatMessage.SystemMessage(REFLECTION_SYSTEM_PROMPT),
        buildReflectionUserMessage(messages, trigger, citedBullets, promptBullets));

    try {
      AgentStep step = model.next(request, null, List.of());
      if (step instanceof AgentStep.AssistantStep assistant) {
        String content = assistant.content();
        if (content != null && !content.isBlank()) return content.trim();
      }
    } catch (Exception ignored) {
      // 模型调用失败则跳过反思，绝不阻塞
    }
    return null;
  }

  private static ChatMessage.UserMessage buildReflectionUserMessage(
      List<ChatMessage> messages,
      ReflectionTrigger trigger,
      Set<String> citedBullets,
      Set<String> promptBullets) {

    StringBuilder sb = new StringBuilder();
    sb.append("Reflect on this completed agent turn.\n\n");
    sb.append("Turn ended because: ").append(triggerLabel(trigger)).append("\n\n");
    if (!citedBullets.isEmpty()) {
      sb.append("Cited bullets: ");
      for (String id : citedBullets) {
        sb.append("[bullet:").append(id).append("] ");
      }
      sb.append("\n\n");
    }
    if (!promptBullets.isEmpty()) {
      sb.append("Available bullets from prompt context: ");
      for (String id : promptBullets) {
        sb.append("[bullet:").append(id).append("] ");
      }
      sb.append("\n\n");
    }
    sb.append("Conversation (most recent first):\n");

    int shown = 0;
    int maxToShow = 20;
    for (int i = messages.size() - 1; i >= 0 && shown < maxToShow; i--) {
      ChatMessage msg = messages.get(i);
      String formatted = formatForReflection(msg);
      if (formatted != null) {
        sb.append(formatted).append("\n");
        shown++;
      }
    }

    return new ChatMessage.UserMessage(sb.toString());
  }

  private static String formatForReflection(ChatMessage msg) {
    if (msg instanceof ChatMessage.UserMessage m) {
      return "[USER] " + truncate(m.content(), 500);
    } else if (msg instanceof ChatMessage.AssistantMessage m) {
      return "[ASSISTANT] " + truncate(m.content(), 500);
    } else if (msg instanceof ChatMessage.ToolResultMessage m) {
      String flag = m.isError() ? " [ERROR]" : "";
      return "[TOOL_RESULT: " + m.toolName() + flag + "] " + truncate(m.content(), 500);
    } else if (msg instanceof ChatMessage.AssistantToolCallMessage m) {
      return "[TOOL_CALL: " + m.toolName() + "] " + truncate(String.valueOf(m.input()), 300);
    }
    return null;
  }

  private static String triggerLabel(ReflectionTrigger trigger) {
    return switch (trigger) {
      case TOOL_ERROR -> "tool errors occurred";
      case MAX_STEPS -> "max tool steps reached";
      case CANCELLED -> "user cancelled the turn";
      case USER_DISSATISFACTION -> "user expressed dissatisfaction";
      default -> "unknown";
    };
  }

  private static String buildReflectionTitle(ReflectionTrigger trigger) {
    return switch (trigger) {
      case TOOL_ERROR -> "Reflection on tool errors";
      case MAX_STEPS -> "Reflection on incomplete turn";
      case CANCELLED -> "Reflection on cancelled turn";
      case USER_DISSATISFACTION -> "Reflection on user feedback";
      default -> "Reflection";
    };
  }

  public static Set<String> extractCitations(List<ChatMessage> messages) {
    Set<String> ids = new HashSet<>();
    for (ChatMessage msg : messages) {
      String haystack = null;
      if (msg instanceof ChatMessage.AssistantMessage m) {
        haystack = m.content();
      } else if (msg instanceof ChatMessage.AssistantToolCallMessage m) {
        haystack = String.valueOf(m.input());
      }
      if (haystack == null) continue;
      Matcher matcher = BULLET_CITE.matcher(haystack);
      while (matcher.find()) {
        ids.add(matcher.group(1));
      }
    }
    return ids;
  }

  static Set<String> extractPromptBullets(List<ChatMessage> messages) {
    Set<String> ids = new HashSet<>();
    for (ChatMessage msg : messages) {
      if (msg instanceof ChatMessage.SystemMessage m && m.content() != null) {
        Matcher matcher = BULLET_CITE.matcher(m.content());
        while (matcher.find()) {
          ids.add(matcher.group(1));
        }
      }
    }
    return ids;
  }

  public static Map<String, String> parseBulletTags(String reflection) {
    Map<String, String> tags = new HashMap<>();
    int start = reflection.indexOf("### Bullet Tags");
    if (start < 0) return tags;
    int headingEnd = reflection.indexOf('\n', start);
    if (headingEnd < 0) return tags;
    int nextHeading = reflection.indexOf("\n###", headingEnd + 1);
    String body = nextHeading > 0
        ? reflection.substring(headingEnd + 1, nextHeading)
        : reflection.substring(headingEnd + 1);
    for (String line : body.split("\\R")) {
      String trimmed = line.strip();
      if (trimmed.equals("None.") || trimmed.equals("None cited.")) break;
      Matcher m = BULLET_CITE.matcher(trimmed);
      if (m.find()) {
        String id = m.group(1);
        String tag = trimmed.substring(m.end()).replace(":", "").strip().toLowerCase();
        if (tag.equals("helpful") || tag.equals("harmful")) {
          tags.put(id, tag);
        }
      }
    }
    return tags;
  }

  private static void applyBulletTags(MemoryManager memory, Map<String, String> tags) {
    applyBulletTagsAndCollect(memory, tags);
  }

  private static List<ExperienceChain.CountChange> applyBulletTagsAndCollect(
      MemoryManager memory, Map<String, String> tags) {
    List<ExperienceChain.CountChange> changes = new ArrayList<>();
    if (tags == null || tags.isEmpty()) return changes;
    for (var entry : tags.entrySet()) {
      String id = entry.getKey();
      String tag = entry.getValue();
      boolean updated = false;
      if ("helpful".equals(tag)) {
        updated = memory.incrementCounters(id, 1, 0);
      } else if ("harmful".equals(tag)) {
        updated = memory.incrementCounters(id, 0, 1);
      }
      if (!updated) continue;
      memory.list().stream()
          .filter(item -> id.equals(item.bulletId()) && item.isBullet())
          .findFirst()
          .ifPresent(item -> changes.add(new ExperienceChain.CountChange(
              id, tag, item.helpfulCount(), item.harmfulCount())));
    }
    return changes;
  }

  private static String truncate(String text, int maxLen) {
    if (text == null) return "";
    String normalized = text.replaceAll("\\s+", " ").trim();
    return normalized.length() > maxLen ? normalized.substring(0, maxLen) + "..." : normalized;
  }

  static String extractReusableLesson(String reflection) {
    int start = reflection.indexOf("### Reusable Lesson");
    if (start < 0) {
      start = reflection.indexOf("### Reusable");
    }
    if (start < 0) return "";
    int headingEnd = reflection.indexOf('\n', start);
    if (headingEnd < 0) return "";
    int nextHeading = reflection.indexOf("\n###", headingEnd + 1);
    String body = nextHeading > 0
        ? reflection.substring(headingEnd + 1, nextHeading)
        : reflection.substring(headingEnd + 1);
    String cleaned = body.strip();
    if (cleaned.equals("Nothing.") || cleaned.isBlank()) return "";
    return cleaned;
  }

  private static String sectionForTrigger(ReflectionTrigger trigger) {
    return switch (trigger) {
      case TOOL_ERROR -> "common_mistakes";
      case MAX_STEPS -> "strategies";
      case CANCELLED -> "common_mistakes";
      case USER_DISSATISFACTION -> "common_mistakes";
      default -> "general";
    };
  }

  private static List<String> buildBulletTags(
      ReflectionTrigger trigger, String lesson, String reflection) {
    LinkedHashSet<String> tags = new LinkedHashSet<>();
    tags.add("reflection");
    tags.add("auto");
    tags.add(trigger.name().toLowerCase());

    String lower = (lesson + "\n" + reflection).toLowerCase();
    addTagIf(tags, "windows", containsAny(lower, "windows", "powershell", "cmd.exe", "findstr"));
    addTagIf(tags, "background_tasks",
        containsAny(lower, "background task", "background_tasks", "health_url", "health_port"));
    addTagIf(tags, "service",
        containsAny(lower, "service", "server", "port", "spring boot", "next dev"));
    addTagIf(tags, "run_command",
        containsAny(lower, "run_command", "shell command", "cmd.exe", "powershell"));
    addTagIf(tags, "edit_file", containsAny(lower, "edit_file", "oldtext", "oldtext was not found"));
    addTagIf(tags, "write_file", containsAny(lower, "write_file"));
    addTagIf(tags, "build", containsAny(lower, "compile", "compilation", "build failed", "mvn compile"));
    addTagIf(tags, "testing",
        containsAny(lower, "mvn test", "test suite", "run tests", "pytest", "gradle test"));
    addTagIf(tags, "imports", containsAny(lower, " import ", " imports", "import."));
    addTagIf(tags, "tool_usage",
        containsAny(lower, "tool parameter", "parameter description", "function call", "tool call", "list operation"));
    addTagIf(tags, "undo", containsAny(lower, "undo", "undo_list"));
    addTagIf(tags, "streaming", containsAny(lower, "sse", "stream", "streaming"));

    return new ArrayList<>(tags);
  }

  private static void addTagIf(Set<String> tags, String tag, boolean condition) {
    if (condition) {
      tags.add(tag);
    }
  }

  private static boolean containsAny(String text, String... needles) {
    for (String needle : needles) {
      if (text.contains(needle)) {
        return true;
      }
    }
    return false;
  }

  static boolean shouldWriteBullet(String lesson, String reflection) {
    if (lesson == null || lesson.isBlank()) {
      return false;
    }
    String normalized = lesson.replaceAll("\\s+", " ").trim().toLowerCase();
    if (normalized.length() < 28) {
      return false;
    }
    if (normalized.equals("nothing.") || normalized.equals("be more careful.")
        || normalized.equals("be more careful") || normalized.equals("try again")) {
      return false;
    }
    if (containsAny(normalized, "more careful", "pay more attention", "do better", "be careful")
        && !containsSpecificitySignal(normalized + "\n" + reflection.toLowerCase())) {
      return false;
    }
    return containsActionSignal(normalized) && containsSpecificitySignal(normalized + "\n" + reflection.toLowerCase());
  }

  /** 工具失败本身就可行动；不能因为模型写了中文就丢掉这条经验。 */
  static boolean shouldWriteBullet(ReflectionTrigger trigger, String lesson, String reflection) {
    if (trigger == ReflectionTrigger.TOOL_ERROR && lesson != null) {
      String normalized = lesson.replaceAll("\\s+", " ").trim();
      if (normalized.length() >= 20 && !normalized.equalsIgnoreCase("nothing.")
          && !normalized.equalsIgnoreCase("be more careful.")) return true;
    }
    return shouldWriteBullet(lesson, reflection);
  }

  private static boolean containsActionSignal(String text) {
    return containsAny(text,
        "before", "after", "when", "use ", "avoid", "check", "verify",
        "run ", "grep", "read ", "write ", "keep ", "confirm",
        "omit ", "exclude ", "look up", "call ",
        "应该", "需要", "必须", "避免", "检查", "确认", "先", "重新", "使用");
  }

  private static boolean containsSpecificitySignal(String text) {
    return containsAny(text,
        "windows", "powershell", "cmd.exe", "run_command", "edit_file", "write_file",
        "mvn", "gradle", "pytest", "import", "server", "port", "health_url",
        "background task", "stream", "sse", ".java", ".md",
        "tool parameter", "parameter description", "function call", "tool call",
        "list operation", "undo", "undo_list", "工具", "参数", "命令", "接口", "连接", "网络");
  }
}
