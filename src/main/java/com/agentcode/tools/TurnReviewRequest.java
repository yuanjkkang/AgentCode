package com.agentcode.tools;

import java.nio.file.Path;
import java.util.List;

/** 本轮改动审查请求。 */
public record TurnReviewRequest(List<Path> changedFiles, boolean canUndo) {
  public TurnReviewRequest {
    changedFiles = changedFiles == null ? List.of() : List.copyOf(changedFiles);
  }
}
