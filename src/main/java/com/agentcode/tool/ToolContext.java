package com.agentcode.tool;

import com.agentcode.delivery.DeliveryController;
import com.agentcode.fs.PathRuleService;
import com.agentcode.fs.RejectingSecretReadPrompt;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.hooks.HookService;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.TurnIntent;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.EvidenceLedger;
import java.nio.file.Path;

/**
 * 单次调用的执行上下文。{@code withXxx} 必须返回完整副本，
 * 避免循环写入回合或工具调用编号时丢掉后续字段。
 *
 * <p>未注入审查提示时使用 {@link RejectingFileReviewPrompt}，无交互则拒绝写入。
 * 未注入 {@link ModeController} 时保持第一期行为，不按模式拦截工具。
 * 未注入 {@link PathRuleService} 时仍启用该工作区的默认路径规则。
 * 未注入 {@link SecretReadPrompt} 时拒绝配置文件的本次读取。
 * {@code headless} 为 true 时，提问类工具不得暂停本轮。
 * 未注入 {@link TestRunStore} 时不记录测试结果，保持第三期行为。
 * 未注入 {@link HookService} 时，探索子循环不跑钩子。
 * {@code supportsImages} 由装配层按当前模型写入；未写入时不能看图。
 * {@code maxSteps} 由主循环写入；探索子循环优先使用该值，避免并发会话改写共享运行器。
 * {@code turnIntent} 缺省为修改轮；评估轮由主循环写到单次调用副本上。
 * 未注入 {@link DeliveryController} 时不追加交付拦截。
 * 未注入 {@link EvidenceLedger} 时不记录、不核对阅读证据。
 * {@code turnCallScope} 由主循环每轮创建；未提供时探索子循环使用默认推理强度。
 */
public record ToolContext(
    Path cwd,
    PermissionManager permissions,
    String toolCallId,
    String turnId,
    FileReviewPrompt fileReviewPrompt,
    ModeController modeController,
    PathRuleService pathRuleService,
    SecretReadPrompt secretReadPrompt,
    boolean headless,
    TestRunStore testRunStore,
    HookService hookService,
    boolean supportsImages,
    int maxSteps,
    TurnIntent turnIntent,
    DeliveryController deliveryController,
    EvidenceLedger evidenceLedger,
    TurnCallScope turnCallScope
) {

  public ToolContext(Path cwd, PermissionManager permissions) {
    this(cwd, permissions, null, null, RejectingFileReviewPrompt.INSTANCE, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0, TurnIntent.WORK, null, null);
  }

  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId) {
    this(cwd, permissions, toolCallId, null, RejectingFileReviewPrompt.INSTANCE, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0, TurnIntent.WORK, null, null);
  }

  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId, String turnId) {
    this(cwd, permissions, toolCallId, turnId, RejectingFileReviewPrompt.INSTANCE, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0, TurnIntent.WORK, null, null);
  }

  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId, String turnId,
      FileReviewPrompt fileReviewPrompt) {
    this(cwd, permissions, toolCallId, turnId, fileReviewPrompt, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0, TurnIntent.WORK, null, null);
  }

  /** 兼容旧的 14 字段构造。未注入交付控制器时不追加交付拦截。 */
  public ToolContext(
      Path cwd,
      PermissionManager permissions,
      String toolCallId,
      String turnId,
      FileReviewPrompt fileReviewPrompt,
      ModeController modeController,
      PathRuleService pathRuleService,
      SecretReadPrompt secretReadPrompt,
      boolean headless,
      TestRunStore testRunStore,
      HookService hookService,
      boolean supportsImages,
      int maxSteps,
      TurnIntent turnIntent
  ) {
    this(cwd, permissions, toolCallId, turnId, fileReviewPrompt, modeController, pathRuleService,
        secretReadPrompt, headless, testRunStore, hookService, supportsImages, maxSteps, turnIntent,
        null, null);
  }

  /** 兼容旧的 15 字段构造。未注入阅读证据时不记录、不核对。 */
  public ToolContext(
      Path cwd,
      PermissionManager permissions,
      String toolCallId,
      String turnId,
      FileReviewPrompt fileReviewPrompt,
      ModeController modeController,
      PathRuleService pathRuleService,
      SecretReadPrompt secretReadPrompt,
      boolean headless,
      TestRunStore testRunStore,
      HookService hookService,
      boolean supportsImages,
      int maxSteps,
      TurnIntent turnIntent,
      DeliveryController deliveryController
  ) {
    this(cwd, permissions, toolCallId, turnId, fileReviewPrompt, modeController, pathRuleService,
        secretReadPrompt, headless, testRunStore, hookService, supportsImages, maxSteps, turnIntent,
        deliveryController, null);
  }

  /** 兼容旧的 16 字段构造。 */
  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId, String turnId,
      FileReviewPrompt fileReviewPrompt, ModeController modeController, PathRuleService pathRuleService,
      SecretReadPrompt secretReadPrompt, boolean headless, TestRunStore testRunStore, HookService hookService,
      boolean supportsImages, int maxSteps, TurnIntent turnIntent, DeliveryController deliveryController,
      EvidenceLedger evidenceLedger) {
    this(cwd, permissions, toolCallId, turnId, fileReviewPrompt, modeController, pathRuleService,
        secretReadPrompt, headless, testRunStore, hookService, supportsImages, maxSteps, turnIntent,
        deliveryController, evidenceLedger, null);
  }

  public ToolContext {
    if (fileReviewPrompt == null) fileReviewPrompt = RejectingFileReviewPrompt.INSTANCE;
    if (secretReadPrompt == null) secretReadPrompt = RejectingSecretReadPrompt.INSTANCE;
    if (turnIntent == null) turnIntent = TurnIntent.WORK;
  }

  public ToolContext withToolCallId(String toolCallId) {
    return copy(this.cwd, this.permissions, toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withTurnId(String turnId) {
    return copy(this.cwd, this.permissions, this.toolCallId, turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withFileReviewPrompt(FileReviewPrompt fileReviewPrompt) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withModeController(ModeController modeController) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withPathRuleService(PathRuleService pathRuleService) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withSecretReadPrompt(SecretReadPrompt secretReadPrompt) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withHeadless(boolean headless) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withTestRunStore(TestRunStore testRunStore) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withHookService(HookService hookService) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withSupportsImages(boolean supportsImages) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  public ToolContext withMaxSteps(int maxSteps) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, maxSteps, this.turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  /** 把本轮目标写到单次调用副本上，不改循环持有的上下文。 */
  public ToolContext withTurnIntent(TurnIntent turnIntent) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, turnIntent,
        this.deliveryController, this.evidenceLedger);
  }

  /** 把交付控制器写到上下文。未注入时保持旧调用方行为。 */
  public ToolContext withDeliveryController(DeliveryController deliveryController) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        deliveryController, this.evidenceLedger);
  }

  /** 把阅读证据账本写到上下文。未注入时不记录、不核对。 */
  public ToolContext withEvidenceLedger(EvidenceLedger evidenceLedger) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps, this.turnIntent,
        this.deliveryController, evidenceLedger);
  }

  public ToolContext withTurnCallScope(TurnCallScope turnCallScope) {
    return new ToolContext(cwd, permissions, toolCallId, turnId, fileReviewPrompt,
        modeController, pathRuleService, secretReadPrompt, headless, testRunStore, hookService,
        supportsImages, maxSteps, turnIntent, deliveryController, evidenceLedger, turnCallScope);
  }

  private ToolContext copy(
      Path cwd,
      PermissionManager permissions,
      String toolCallId,
      String turnId,
      FileReviewPrompt fileReviewPrompt,
      ModeController modeController,
      PathRuleService pathRuleService,
      SecretReadPrompt secretReadPrompt,
      boolean headless,
      TestRunStore testRunStore,
      HookService hookService,
      boolean supportsImages,
      int maxSteps,
      TurnIntent turnIntent,
      DeliveryController deliveryController,
      EvidenceLedger evidenceLedger
  ) {
    return new ToolContext(cwd, permissions, toolCallId, turnId, fileReviewPrompt,
        modeController, pathRuleService, secretReadPrompt, headless, testRunStore, hookService,
        supportsImages, maxSteps, turnIntent, deliveryController, evidenceLedger, turnCallScope);
  }
}
