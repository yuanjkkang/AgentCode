package com.agentcode.session;

/**
 * 本轮是否核对结论路径。
 *
 * @param answerTurn 评估轮
 * @param deliveryActive 已进入交付路径
 * @param usedReadingTools 本轮成功执行过阅读、搜索、查询或探索
 * @param dailyWriteOnly 日常明确操作且只回报执行结果
 */
public record CheckContext(
    boolean answerTurn,
    boolean deliveryActive,
    boolean usedReadingTools,
    boolean dailyWriteOnly
) {
  public static CheckContext reading() {
    return new CheckContext(false, false, true, false);
  }

  public static CheckContext dailyWrite() {
    return new CheckContext(false, false, false, true);
  }
}
