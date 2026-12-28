package com.agentcode.delivery;

/** 一条验收场景及其结果。没跑成不能写成失败。 */
public record AcceptanceItem(int index, String text, String result) {
  public AcceptanceItem {
    text = text == null ? "" : text;
    result = result == null ? "" : result;
  }

  public boolean failed() {
    return "失败".equals(result);
  }

  public boolean unresolvedManual() {
    return "无法自动验证".equals(result);
  }
}
