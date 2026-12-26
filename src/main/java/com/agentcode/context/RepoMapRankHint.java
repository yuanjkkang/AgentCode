package com.agentcode.context;

import java.util.List;

/** 摘要超预算时的排序提示。空 hint 保持第三期按路径截断。 */
public record RepoMapRankHint(String taskText, List<String> editedRelativePaths) {
  public static final RepoMapRankHint NONE = new RepoMapRankHint("", List.of());

  public RepoMapRankHint {
    taskText = taskText == null ? "" : taskText;
    editedRelativePaths = editedRelativePaths == null ? List.of() : List.copyOf(editedRelativePaths);
  }

  public boolean isEmpty() {
    return taskText.isBlank() && editedRelativePaths.isEmpty();
  }
}
