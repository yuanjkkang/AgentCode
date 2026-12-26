package com.agentcode.mode;

import com.agentcode.permissions.PermissionManager;

/**
 * 每个会话一份的当前模式控制器。
 *
 * <p>回合边界只由本类对外暴露。三端每轮调用 {@link #beginTurn()} 和 {@link #endTurn()}，
 * 再由本类转给绑定的 {@link PermissionManager}。本轮进行中只接受确认计划的执行选项，
 * 以及写文件询问里的“本轮允许编辑所有文件”。
 */
public final class ModeController {
  static final String TURN_RUNNING_MESSAGE = "本轮仍在进行，请先停止或等待本轮结束再切换模式。";

  private AgentMode current = AgentMode.ASK;
  private AgentMode modeBeforePlan = AgentMode.ASK;
  private boolean turnRunning;
  private PermissionManager permissions;

  public AgentMode current() {
    return current;
  }

  public AgentMode modeBeforePlan() {
    return modeBeforePlan;
  }

  public boolean isTurnRunning() {
    return turnRunning;
  }

  /**
   * 绑定当前会话的权限对象。{@code PermissionManager.rebind} 后必须重新绑定，
   * 控制器实例本身不重建。
   */
  public void bindPermissions(PermissionManager permissions) {
    this.permissions = permissions;
  }

  public void beginTurn() {
    turnRunning = true;
    if (permissions != null) permissions.beginTurn();
  }

  public void endTurn() {
    if (permissions != null) permissions.endTurn();
    turnRunning = false;
    // 本轮允许编辑只覆盖这一轮。空闲切入后若没有发消息，不会走到这里。
    if (current == AgentMode.EDIT_TURN) {
      current = AgentMode.ASK;
    }
  }

  public ModeChangeResult switchIdle(AgentMode next) {
    if (next == null) {
      return ModeChangeResult.rejected(current, "无法识别的模式。");
    }
    if (turnRunning) {
      return ModeChangeResult.rejected(current, TURN_RUNNING_MESSAGE);
    }
    apply(next);
    return ModeChangeResult.ok(current, "已切换到" + current.label() + "。");
  }

  public ModeChangeResult confirmPlan(PlanConfirmChoice choice) {
    if (choice == PlanConfirmChoice.EXECUTE_ASK) {
      current = AgentMode.ASK;
      return ModeChangeResult.ok(current, "已确认计划，回到改前询问。");
    }
    if (choice == PlanConfirmChoice.EXECUTE_EDIT_TURN) {
      current = AgentMode.EDIT_TURN;
      return ModeChangeResult.ok(current, "已确认计划，本轮允许编辑。");
    }
    return ModeChangeResult.rejected(current, "计划确认未选择执行，仍停在计划模式。");
  }

  public ModeChangeResult allowAllEditsThisTurn() {
    current = AgentMode.EDIT_TURN;
    return ModeChangeResult.ok(current, "本轮允许编辑所有文件。");
  }

  public ModeChangeResult leavePlan() {
    if (turnRunning) {
      return ModeChangeResult.rejected(current, TURN_RUNNING_MESSAGE);
    }
    if (current != AgentMode.PLAN) {
      return ModeChangeResult.rejected(current, "当前不在计划模式。");
    }
    AgentMode next = modeBeforePlan;
    if (next == null || next == AgentMode.PLAN || next == AgentMode.EDIT_TURN) {
      next = AgentMode.ASK;
    }
    current = next;
    return ModeChangeResult.ok(current, "已离开计划，回到" + current.label() + "。");
  }

  /**
   * 从会话事件恢复模式。已过期的 {@code EDIT_TURN} 恢复为改前询问。
   */
  public void restore(AgentMode mode, AgentMode previousMode) {
    AgentMode restored = mode == null || mode == AgentMode.EDIT_TURN ? AgentMode.ASK : mode;
    this.current = restored;
    if (previousMode == null || previousMode == AgentMode.EDIT_TURN) {
      this.modeBeforePlan = AgentMode.ASK;
    } else {
      this.modeBeforePlan = previousMode;
    }
  }

  /** TUI Shift+Tab 的固定循环顺序。 */
  public AgentMode nextCycleMode() {
    return switch (current) {
      case ASK -> AgentMode.EDIT_TURN;
      case EDIT_TURN -> AgentMode.ASK_ALL;
      case ASK_ALL -> AgentMode.PLAN;
      case PLAN -> AgentMode.READONLY;
      case READONLY -> AgentMode.ASK;
    };
  }

  private void apply(AgentMode next) {
    if (next == AgentMode.PLAN && current != AgentMode.PLAN) {
      // 进入计划时记住进入前的模式；若当时是本轮允许编辑，离开计划时按过期处理。
      modeBeforePlan = current == AgentMode.EDIT_TURN ? AgentMode.ASK : current;
    }
    current = next;
  }
}
