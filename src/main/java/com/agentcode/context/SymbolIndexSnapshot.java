package com.agentcode.context;

import java.util.List;

/**
 * 一次符号情报快照。失败时记录为空，不假装已经扫完。
 */
public record SymbolIndexSnapshot(
    List<SymbolRecord> records,
    boolean failed,
    String failure
) {
  public SymbolIndexSnapshot {
    records = records == null ? List.of() : List.copyOf(records);
    failure = failure == null ? "" : failure;
  }

  public static SymbolIndexSnapshot failed(String reason) {
    return new SymbolIndexSnapshot(List.of(), true, reason);
  }
}
