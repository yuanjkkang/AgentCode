package com.agentcode.instructions;

import com.agentcode.context.RepoMapService;
import com.agentcode.context.RepoMapSnapshot;
import com.agentcode.fs.PathRuleService;
import java.nio.file.Path;
import java.util.List;

/**
 * 生产路径的唯一系统提示组装入口。
 *
 * <p>先刷新路径规则，再读取指令文件，并在后续步骤插入仓库摘要。
 */
public final class SystemPromptAssembler {
  private final RepoMapService repoMapService;

  public SystemPromptAssembler(RepoMapService repoMapService) {
    this.repoMapService = repoMapService;
  }

  public String assemble(Path executionCwd, String permissionSummary) {
    if (executionCwd != null) {
      PathRuleService.defaultFor(executionCwd).reload(executionCwd);
    }
    String prompt = InstructionLoader.systemPrompt(executionCwd, permissionSummary);
    if (repoMapService == null || executionCwd == null) return prompt;
    RepoMapSnapshot snapshot = repoMapService.snapshot(executionCwd);
    if (snapshot == null || snapshot.failed() || snapshot.text() == null || snapshot.text().isBlank()) {
      return prompt;
    }
    return insertRepoMap(prompt, snapshot);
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
}
