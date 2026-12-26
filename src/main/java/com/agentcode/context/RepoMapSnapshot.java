package com.agentcode.context;

/** 一次仓库结构摘要的结果。{@code failed=true} 时调用方省略摘要。 */
public record RepoMapSnapshot(String text, boolean truncated, boolean failed, boolean taskTrimmed) {
  public RepoMapSnapshot(String text, boolean truncated, boolean failed) {
    this(text, truncated, failed, false);
  }
}
