package com.agentcode.fs;

import java.util.List;

/** 某个工作区当前生效的忽略规则快照。损坏时后续读写失败关闭。 */
public record PathRuleSnapshot(boolean valid, List<String> invalidLines, List<String> patterns) {
  public PathRuleSnapshot {
    invalidLines = invalidLines == null ? List.of() : List.copyOf(invalidLines);
    patterns = patterns == null ? List.of() : List.copyOf(patterns);
  }

  public static PathRuleSnapshot ok(List<String> patterns) {
    return new PathRuleSnapshot(true, List.of(), patterns);
  }

  public static PathRuleSnapshot invalid(List<String> invalidLines) {
    return new PathRuleSnapshot(false, invalidLines, List.of());
  }
}
