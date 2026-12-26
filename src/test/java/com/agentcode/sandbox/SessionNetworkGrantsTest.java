package com.agentcode.sandbox;

import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalRequest;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.permissions.SessionNetworkGrants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionNetworkGrantsTest {
  @Test
  void allowedHostSurvivesRebindButNotAnotherSession() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-network-grants");
    Path other = Files.createTempDirectory("agentcode-network-grants-other");
    SessionNetworkGrants grants = new SessionNetworkGrants();
    List<CommandApprovalRequest> firstAsks = new ArrayList<>();
    PermissionManager first = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-network-grants", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE,
        null,
        request -> {
          firstAsks.add(request);
          return new CommandApprovalDecision(true, request.networkHosts(), false, List.of());
        },
        grants);

    assertTrue(first.authorizeCommand("git", List.of("fetch", "https://example.com/repo.git")).allowed());
    assertEquals(1, firstAsks.size());

    List<CommandApprovalRequest> reboundAsks = new ArrayList<>();
    PermissionManager rebound = first.rebind(other, request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE,
        first.modeController(),
        request -> {
          reboundAsks.add(request);
          return CommandApprovalDecision.deny();
        });
    assertTrue(rebound.authorizeCommand("git", List.of("fetch", "https://example.com/other.git")).allowed());
    assertEquals(0, reboundAsks.size());
    assertTrue(rebound.networkGrants() == grants);

    List<CommandApprovalRequest> otherAsks = new ArrayList<>();
    PermissionManager anotherSession = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-network-grants-other", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE,
        null,
        request -> {
          otherAsks.add(request);
          return CommandApprovalDecision.deny();
        },
        new SessionNetworkGrants());
    assertFalse(anotherSession.authorizeCommand("git", List.of("fetch", "https://example.com/c.git")).allowed());
    assertEquals(1, otherAsks.size());
  }

  @Test
  void twoHostsOnlyRememberTheAllowedHost() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-network-two-hosts");
    SessionNetworkGrants grants = new SessionNetworkGrants();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-network-two-hosts", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE,
        null,
        request -> new CommandApprovalDecision(true, List.of("example.com"), false, List.of()),
        grants);

    var decision = permissions.authorizeCommand("git",
        List.of("fetch", "https://example.com/a.git", "https://example.org/b.git"));

    assertFalse(decision.allowed());
    assertTrue(grants.isAllowed("example.com"));
    assertFalse(grants.isAllowed("example.org"));
  }
}
