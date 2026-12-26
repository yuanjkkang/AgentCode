package com.agentcode.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalPrompt;
import com.agentcode.permissions.CommandApprovalRequest;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandApprovalTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void npmInstallAsksNetworkOnceAndCanRunDoesNotPrompt() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-npm-install-approval");
    AtomicInteger permissionAsks = new AtomicInteger();
    List<CommandApprovalRequest> approvals = new ArrayList<>();
    CommandApprovalPrompt prompt = request -> {
      approvals.add(request);
      return CommandApprovalDecision.deny();
    };
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-npm-install", ".json")),
        request -> {
          permissionAsks.incrementAndGet();
          return com.agentcode.permissions.PermissionDecision.DENY_ONCE;
        },
        null,
        prompt,
        new SessionNetworkGrants());

    assertTrue(permissions.canRun("npm", List.of("install")));
    assertEquals(0, permissionAsks.get());

    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "npm install"),
        new ToolContext(cwd, permissions));

    assertFalse(result.ok(), result.output());
    assertEquals(1, approvals.size());
    assertTrue(approvals.getFirst().needsNetwork());
    assertEquals(0, permissionAsks.get());
  }
}
