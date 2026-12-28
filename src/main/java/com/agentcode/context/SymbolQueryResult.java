package com.agentcode.context;

import java.util.List;

/**
 * 符号查询结果。没有命中时 {@code hits} 为空，由调用方写成明确说明。
 */
public record SymbolQueryResult(
    List<SymbolQueryHit> hits,
    boolean truncated,
    boolean failed,
    boolean unsupported,
    String message
) {
  public SymbolQueryResult {
    hits = hits == null ? List.of() : List.copyOf(hits);
    message = message == null ? "" : message;
  }

  public static SymbolQueryResult failed(String message) {
    return new SymbolQueryResult(List.of(), false, true, false, message);
  }

  public static SymbolQueryResult unsupported(String message, List<SymbolQueryHit> locations) {
    return new SymbolQueryResult(locations, false, false, true, message);
  }
}
