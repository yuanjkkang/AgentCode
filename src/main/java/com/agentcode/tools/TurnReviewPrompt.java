package com.agentcode.tools;

import java.util.List;

/**
 * 向用户展示本轮改动列表，并返回接受或撤销。
 *
 * <p>实现不得写磁盘。无交互环境必须失败关闭（返回撤销或拒绝）。
 */
public interface TurnReviewPrompt {
  TurnReviewDecision review(TurnReviewRequest request);
}
