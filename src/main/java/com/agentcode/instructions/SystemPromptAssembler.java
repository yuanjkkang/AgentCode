package com.agentcode.instructions;

import com.agentcode.context.RepoMapRankHint;
import com.agentcode.context.RepoMapService;
import com.agentcode.context.RepoMapSnapshot;
import com.agentcode.evaluation.StrategySnapshot;
import com.agentcode.fs.PathRuleService;
import com.agentcode.memory.MemoryEntry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 生产路径的唯一系统提示组装入口。
 *
 * <p>先刷新路径规则，再读取指令文件，并在后续步骤插入仓库摘要。
 */
public final class SystemPromptAssembler {
  private static final String COMMON_FORMAT = """
      Choose the answer format by content. Lead with the conclusion and keep any required conclusion, evidence, unknowns and next steps.
      Simple answers and execution reports: one or two sentences or short paragraphs, no diagrams.
      Comparing several items on several attributes: a Markdown table. Parallel points or steps: a list.
      Code and configuration: fenced code blocks with a language tag. Cite locations as path:line.
      Diagram rules: usually at most 2 per answer unless the user asks for more. Explain the point in one or two sentences outside the diagram and put evidence paths in the text outside it. Draw only verified relationships. Wrap flowchart node labels in double quotes. Never use click statements or init directives.
      """;
  private static final String RICH_FORMAT = """
      For call chains or interaction sequences across several objects, include a Mermaid sequenceDiagram. For flows, branches or module dependencies, include a Mermaid flowchart. Use a fenced code block tagged mermaid.
      """;
  private static final String TEXT_FORMAT = """
      This answer is shown as text. Prefer numbered steps or indented lists for call chains and flows; output Mermaid only when the user explicitly asks for a diagram. This limit applies to the reply only: content written into files, such as delivery documents, may still use Mermaid.
      """;

  /** 按呈现环境给出格式引导。只进入请求副本，共用组装器的各端互不影响。 */
  public static String formatGuidance(ResponseSurface surface) {
    if (surface == null) return "";
    return (COMMON_FORMAT + (surface == ResponseSurface.RICH ? RICH_FORMAT : TEXT_FORMAT)).strip();
  }

  private final RepoMapService repoMapService;

  public SystemPromptAssembler(RepoMapService repoMapService) {
    this.repoMapService = repoMapService;
  }

  public String assemble(Path executionCwd, String permissionSummary) {
    return assemble(executionCwd, permissionSummary, StrategySnapshot.NONE);
  }

  /** 带上本轮策略快照。旧的两参方法保持第五期行为，不追加策略。 */
  public String assemble(Path executionCwd, String permissionSummary, StrategySnapshot strategy) {
    return assembleTurn(executionCwd, permissionSummary, strategy).text();
  }

  public String assemble(
      Path executionCwd,
      String permissionSummary,
      StrategySnapshot strategy,
      RepoMapRankHint hint
  ) {
    return assembleTurn(executionCwd, permissionSummary, strategy, hint).text();
  }

  /** 带策略组装，并返回本次实际写入的 Bullet，供经验链记录。 */
  public AssembledPrompt assembleTurn(Path executionCwd, String permissionSummary, StrategySnapshot strategy) {
    return assembleTurn(executionCwd, permissionSummary, strategy, RepoMapRankHint.NONE);
  }

  /** 带策略和摘要排序提示组装。 */
  public AssembledPrompt assembleTurn(
      Path executionCwd,
      String permissionSummary,
      StrategySnapshot strategy,
      RepoMapRankHint hint
  ) {
    if (executionCwd != null) {
      PathRuleService.defaultFor(executionCwd).reload(executionCwd);
    }
    InstructionLoader.PromptAssembly loaded = InstructionLoader.assemblePrompt(executionCwd, permissionSummary);
    String prompt = loaded.text();
    boolean taskTrimmed = false;
    if (repoMapService != null && executionCwd != null) {
      RepoMapSnapshot snapshot = repoMapService.snapshot(executionCwd, hint == null ? RepoMapRankHint.NONE : hint);
      if (snapshot != null && !snapshot.failed() && snapshot.text() != null && !snapshot.text().isBlank()) {
        prompt = insertRepoMap(prompt, snapshot);
        taskTrimmed = snapshot.taskTrimmed();
      }
    }
    prompt = appendStrategy(prompt, strategy);
    prompt = appendEvidence(prompt);
    List<InjectedBullet> bullets = new ArrayList<>();
    for (MemoryEntry bullet : loaded.injectedBullets()) {
      if (bullet == null || bullet.bulletId() == null || bullet.bulletId().isBlank()) continue;
      bullets.add(new InjectedBullet(bullet.bulletId(), bullet.title() == null ? "" : bullet.title()));
    }
    return new AssembledPrompt(prompt, List.copyOf(bullets), taskTrimmed);
  }

  /** 本轮提示文本和实际注入的 Bullet。 */
  public record AssembledPrompt(String text, List<InjectedBullet> bullets, boolean taskTrimmed) {
    public AssembledPrompt(String text, List<InjectedBullet> bullets) {
      this(text, bullets, false);
    }

    public AssembledPrompt {
      text = text == null ? "" : text;
      bullets = bullets == null ? List.of() : List.copyOf(bullets);
    }
  }

  /** 实际写入提示的一条 Bullet。 */
  public record InjectedBullet(String bulletId, String title) {
  }

  /** 摘要放在指令文件之后、技能列表之前。没有技能时，放在经验和待办之前。 */
  static String insertRepoMap(String prompt, RepoMapSnapshot snapshot) {
    String block = "\n## Repository map\n"
        + "This is a structure map, not file contents.\n"
        + snapshot.text().trim() + "\n";
    for (String marker : List.of(
        "\n# Session capabilities\n",
        "\n# Reusable past experience\n",
        "\n# Current active work\n")) {
      int at = prompt.indexOf(marker);
      if (at >= 0) {
        return prompt.substring(0, at) + block + prompt.substring(at);
      }
    }
    String reminderEnd = "</system-reminder>";
    int endAt = prompt.lastIndexOf(reminderEnd);
    if (endAt >= 0) {
      return prompt.substring(0, endAt) + block + prompt.substring(endAt);
    }
    return prompt + "\n\n<system-reminder>" + block + reminderEnd;
  }

  static String appendStrategy(String prompt, StrategySnapshot strategy) {
    if (prompt == null) prompt = "";
    if (strategy == null || strategy.isEmpty() || strategy.promptRequirement().isBlank()) {
      return prompt;
    }
    String block = "\n## Next-turn strategy\n" + strategy.promptRequirement().trim() + "\n";
    String reminderEnd = "</system-reminder>";
    int endAt = prompt.lastIndexOf(reminderEnd);
    if (endAt >= 0) {
      return prompt.substring(0, endAt) + block + prompt.substring(endAt);
    }
    return prompt + "\n\n<system-reminder>" + block + reminderEnd;
  }

  /** 仓库判断、设计判断和验收结论必须带依据。单纯执行日常操作时先给结果。 */
  static String appendEvidence(String prompt) {
    if (prompt == null) prompt = "";
    if (prompt.contains("## Evidence answers")) return prompt;
    String block = """
        
        ## Evidence answers
        涉及仓库判断、设计判断或验收结论时，回答包含结论、依据、未知、下一步。依据至少给出路径。没读到的地方写未知。
        行为结论必须有阅读证据。搜索命中和符号查询只算检索证据，只能作为“先看这里”。
        搜索和查询返回工作区相对路径，依据也用这种写法。问调用方时先用 find_references，再搜索调用点并读命中的生产代码。
        grep_files 默认按普通文本匹配，写正则时把 regex 设为 true。一次没有匹配时先检查搜法和范围，不要连续换词空搜。
        用户询问职责、行为或调用关系时，读完后必须在最终回复里直接回答所问问题，不要只让用户继续指定范围。
        用户已经明确要求做一件日常操作，且本轮只是执行并回报结果时，先给结果；若结果依赖仓库判断，再补依据。
        """;
    String reminderEnd = "</system-reminder>";
    int endAt = prompt.lastIndexOf(reminderEnd);
    if (endAt >= 0) return prompt.substring(0, endAt) + block + prompt.substring(endAt);
    return prompt + "\n\n<system-reminder>" + block + reminderEnd;
  }
}
