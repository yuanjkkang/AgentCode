package com.agentcode.tool;

import com.agentcode.fs.PathRuleService;
import com.agentcode.fs.RejectingSecretReadPrompt;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.hooks.HookService;
import com.agentcode.mode.ModeController;
import com.agentcode.permissions.PermissionManager;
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
    int maxSteps
) {

  public ToolContext(Path cwd, PermissionManager permissions) {
    this(cwd, permissions, null, null, RejectingFileReviewPrompt.INSTANCE, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0);
  }

  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId) {
    this(cwd, permissions, toolCallId, null, RejectingFileReviewPrompt.INSTANCE, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0);
  }

  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId, String turnId) {
    this(cwd, permissions, toolCallId, turnId, RejectingFileReviewPrompt.INSTANCE, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0);
  }

  public ToolContext(Path cwd, PermissionManager permissions, String toolCallId, String turnId,
      FileReviewPrompt fileReviewPrompt) {
    this(cwd, permissions, toolCallId, turnId, fileReviewPrompt, null, null,
        RejectingSecretReadPrompt.INSTANCE, false, null, null, false, 0);
  }

  public ToolContext {
    if (fileReviewPrompt == null) fileReviewPrompt = RejectingFileReviewPrompt.INSTANCE;
    if (secretReadPrompt == null) secretReadPrompt = RejectingSecretReadPrompt.INSTANCE;
  }

  public ToolContext withToolCallId(String toolCallId) {
    return copy(this.cwd, this.permissions, toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withTurnId(String turnId) {
    return copy(this.cwd, this.permissions, this.toolCallId, turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withFileReviewPrompt(FileReviewPrompt fileReviewPrompt) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withModeController(ModeController modeController) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withPathRuleService(PathRuleService pathRuleService) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withSecretReadPrompt(SecretReadPrompt secretReadPrompt) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withHeadless(boolean headless) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, headless,
        this.testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withTestRunStore(TestRunStore testRunStore) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        testRunStore, this.hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withHookService(HookService hookService) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, hookService, this.supportsImages, this.maxSteps);
  }

  public ToolContext withSupportsImages(boolean supportsImages) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, supportsImages, this.maxSteps);
  }

  public ToolContext withMaxSteps(int maxSteps) {
    return copy(this.cwd, this.permissions, this.toolCallId, this.turnId, this.fileReviewPrompt,
        this.modeController, this.pathRuleService, this.secretReadPrompt, this.headless,
        this.testRunStore, this.hookService, this.supportsImages, maxSteps);
  }

  private static ToolContext copy(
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
      int maxSteps
  ) {
    return new ToolContext(cwd, permissions, toolCallId, turnId, fileReviewPrompt,
        modeController, pathRuleService, secretReadPrompt, headless, testRunStore, hookService,
        supportsImages, maxSteps);
  }
}
