package com.agentcode.permissions;

/**
 * 对外 MCP 的写文件提示。已保存允许规则不会问到这里；一旦需要询问就拒绝。
 *
 * <p>不读控制台，也不沿用无控制台自动允许。
 */
public final class SavedRuleOrDenyPrompt implements PermissionPrompt {
  public static final SavedRuleOrDenyPrompt INSTANCE = new SavedRuleOrDenyPrompt();

  private SavedRuleOrDenyPrompt() {
  }

  @Override
  public PermissionDecision ask(PermissionRequest request) {
    return PermissionDecision.DENY_ONCE;
  }
}
