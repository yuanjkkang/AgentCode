package com.agentcode.permissions;

import java.io.Console;

public class ConsolePermissionPrompt implements PermissionPrompt {
  @Override
  public PermissionDecision ask(PermissionRequest request) {
    return askDetailed(request).decision();
  }

  @Override
  public PermissionResponse askDetailed(PermissionRequest request) {
    Console console = System.console();
    if (console == null) {
      System.err.println("[AgentCode] No interactive console available - running in headless mode. "
          + "Edits are auto-allowed; commands are denied. Configure permissions.json for persistent rules.");
      return new PermissionResponse(
          request.kind() == PermissionKind.EDIT ? PermissionDecision.ALLOW_ONCE : PermissionDecision.DENY_ONCE);
    }
    console.printf("%s%nScope: %s%n", request.summary(), request.scope());
    boolean edit = request.kind() == PermissionKind.EDIT;
    console.printf(edit
        ? "[o] 仅这次, [a] 始终允许, [t] 本轮允许这个文件, [e] 本轮允许编辑所有文件, [f] 拒绝并反馈, [d] 拒绝: "
        : "[o] allow once, [a] allow always, [t] allow this turn, [f] reject with feedback, [d] deny: ");
    String answer = console.readLine();
    return switch (answer == null ? "" : answer.trim().toLowerCase()) {
      case "o", "once" -> new PermissionResponse(PermissionDecision.ALLOW_ONCE);
      case "a", "always" -> new PermissionResponse(PermissionDecision.ALLOW_ALWAYS);
      case "t", "turn" -> new PermissionResponse(PermissionDecision.ALLOW_TURN);
      case "e", "edit-all", "all" -> edit
          ? new PermissionResponse(PermissionDecision.ALLOW_ALL_TURN)
          : new PermissionResponse(PermissionDecision.DENY_ONCE);
      case "f", "feedback" -> {
        String feedback = console.readLine("Feedback for the model: ");
        yield new PermissionResponse(PermissionDecision.DENY_WITH_FEEDBACK, feedback);
      }
      default -> new PermissionResponse(PermissionDecision.DENY_ONCE);
    };
  }
}
