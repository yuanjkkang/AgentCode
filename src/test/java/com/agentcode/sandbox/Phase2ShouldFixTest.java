package com.agentcode.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.background.BackgroundTaskRegistry;
import com.agentcode.fs.SecretReadDecision;
import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalRequest;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class Phase2ShouldFixTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void missingCommandApprovalPromptRejectsAskAll() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-default-reject-approval");
    var mode = new com.agentcode.mode.ModeController();
    mode.switchIdle(com.agentcode.mode.AgentMode.ASK_ALL);
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-default-reject", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        mode);

    assertFalse(permissions.authorizeCommand("git", List.of("status")).allowed());
  }

  @Test
  void partialHostAllowRemembersSelectedHostButDoesNotRunCommand() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-partial-host");
    SessionNetworkGrants grants = new SessionNetworkGrants();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-partial-host", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> new CommandApprovalDecision(true, List.of("a.example"), false, List.of()),
        grants);

    var decision = permissions.authorizeCommand("curl",
        List.of("https://a.example/x", "https://b.example/y"));

    assertFalse(decision.allowed());
    assertTrue(decision.denialReason().contains("b.example"), decision.denialReason());
    assertTrue(grants.isAllowed("a.example"));
    assertFalse(grants.isAllowed("b.example"));
  }

  @Test
  void extraHostInDecisionIsNotRemembered() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-extra-host");
    SessionNetworkGrants grants = new SessionNetworkGrants();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-extra-host", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> new CommandApprovalDecision(true, List.of("example.com", "evil.example"), false, List.of()),
        grants);

    var decision = permissions.authorizeCommand("git", List.of("fetch", "https://example.com/repo.git"));

    assertTrue(decision.allowed());
    assertTrue(grants.isAllowed("example.com"));
    assertFalse(grants.isAllowed("evil.example"));
  }

  @Test
  void interpreterCannotOverwriteWorkspaceSecret() throws Exception {
    assumeTrue(isMac());
    Path cwd = Files.createTempDirectory("agentcode-secret-write");
    Path env = cwd.resolve(".env");
    Files.writeString(env, "SECRET_TOKEN=keep\n");
    Files.writeString(cwd.resolve("write_env.py"), """
        from pathlib import Path
        Path('.env').write_text('SECRET_TOKEN=changed\\n')
        """);

    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "python3 write_env.py"),
        allowAll(cwd));

    assertFalse(result.ok(), result.output());
    assertEquals("SECRET_TOKEN=keep\n", Files.readString(env));
  }

  @Test
  void commandCanUseItsOwnTempDirButNotGlobalTmp() throws Exception {
    assumeTrue(isMac());
    Path cwd = Files.createTempDirectory("agentcode-temp-scope");
    Path global = Path.of("/tmp", "agentcode-global-tmp-" + cwd.getFileName() + ".txt");
    Files.deleteIfExists(global);
    Files.writeString(cwd.resolve("write_tmp.py"), """
        import tempfile
        from pathlib import Path
        own = Path(tempfile.gettempdir()) / 'owned.txt'
        own.write_text('owned')
        Path('temp_used.txt').write_text(str(own))
        Path(r'%s').write_text('global')
        """.formatted(global));
    try {
      // 默认沙箱不能写全局 /tmp。外部路径补问若被拒绝，文件也不能出现。
      var result = DefaultTools.create().execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 write_tmp.py"),
          denyOutside(cwd));
      assertFalse(Files.exists(global), result.output());
      assertTrue(Files.exists(cwd.resolve("temp_used.txt")), result.output());
      assertTrue(Files.readString(cwd.resolve("temp_used.txt")).contains("agentcode-cmd-"),
          Files.readString(cwd.resolve("temp_used.txt")));
    } finally {
      Files.deleteIfExists(global);
    }
  }

  @Test
  void workspaceAliasPathIsNotTreatedAsOutside() throws Exception {
    Path workspace = com.agentcode.fs.CanonicalPath.resolve(Files.createTempDirectory("agentcode-alias-outside"));
    String canonical = workspace.toString();
    org.junit.jupiter.api.Assumptions.assumeTrue(canonical.startsWith("/private/var"));
    Path alias = Path.of("/var" + canonical.substring("/private/var".length()), "inside.txt");
    String output = "Operation not permitted: " + alias;

    assertEquals(null, SandboxDenial.outsidePath(output, workspace));
  }

  @Test
  void sandboxCannotReadOrdinaryHomeFile() throws Exception {
    assumeTrue(isMac());
    Path cwd = Files.createTempDirectory("agentcode-home-read");
    Path probe = Path.of(System.getProperty("user.home"), "agentcode-home-probe-" + cwd.getFileName() + ".txt");
    Files.writeString(probe, "home-secret-should-not-leak\n");
    Files.writeString(cwd.resolve("read_home.py"),
        "from pathlib import Path\nprint(Path(r'" + probe + "').read_text())\n");
    try {
      var result = DefaultTools.create().execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 read_home.py"),
          allowAll(cwd));
      assertFalse(result.output().contains("home-secret-should-not-leak"), result.output());
    } finally {
      Files.deleteIfExists(probe);
    }
  }

  @Test
  void consentedNpmrcCanBeReadByCommand() throws Exception {
    assumeTrue(isMac());
    Path cwd = Files.createTempDirectory("agentcode-npmrc-command");
    Files.writeString(cwd.resolve(".npmrc"), "registry=https://registry.example.test\n");
    var context = allowAll(cwd).withSecretReadPrompt(request -> SecretReadDecision.allow());

    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "cat .npmrc"),
        context);

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("registry.example.test"), result.output());
  }

  @Test
  void networkRetryAsksForTheDeniedHost() throws Exception {
    assumeTrue(isMac());
    Path cwd = Files.createTempDirectory("agentcode-network-retry-host");
    Files.writeString(cwd.resolve("fetch_host.py"), """
        import urllib.request
        print(urllib.request.urlopen('https://example.com', timeout=3).status)
        """);
    List<CommandApprovalRequest> approvals = new ArrayList<>();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-network-retry", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> {
          approvals.add(request);
          if (approvals.size() == 1) return CommandApprovalDecision.allowCommand();
          return CommandApprovalDecision.deny();
        },
        new SessionNetworkGrants());

    DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "python3 fetch_host.py"),
        new ToolContext(cwd, permissions));

    // python3 不再算高后果命令，第一次直接在沙箱中执行，不弹审批。网络被沙箱拒绝后才弹一次网络重试审批。
    assertTrue(approvals.size() >= 1, approvals.toString());
    assertTrue(approvals.get(0).needsNetwork());
    assertTrue(approvals.get(0).networkHosts().contains("example.com"), approvals.get(0).toString());
  }

  @Test
  void restartWithoutStarterDoesNotLaunchUnsandboxedProcess() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-restart-no-starter");
    Path marker = cwd.resolve("restarted.txt");
    BackgroundTaskRegistry registry = BackgroundTaskRegistry.get();
    Process process = new ProcessBuilder("sh", "-c", "sleep 8").directory(cwd.toFile()).start();
    var task = registry.start("no-starter", "sleep", List.of("sh", "-c", "sleep 8"), cwd, process,
        "", 0, 1);
    try {
      assertThrows(Exception.class, () -> registry.restart(task.id(), (parts, dir) -> {}));
      assertFalse(Files.exists(marker));
    } finally {
      registry.kill(task.id());
    }
  }

  @Test
  void unauthorizedCurlCannotReachNetwork() throws Exception {
    assumeTrue(isMac());
    Path cwd = Files.createTempDirectory("agentcode-curl-offline");
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-curl-offline", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> CommandApprovalDecision.allowCommand(),
        new SessionNetworkGrants());

    Files.writeString(cwd.resolve("fetch_offline.py"), """
        import urllib.request
        print(urllib.request.urlopen('https://example.com', timeout=3).read()[:20])
        """);
    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "python3 fetch_offline.py"),
        new ToolContext(cwd, permissions));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("<html"), result.output());
  }

  private static ToolContext denyOutside(Path cwd) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-deny-outside", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> request.outsidePaths().isEmpty()
            ? CommandApprovalDecision.allowCommand()
            : CommandApprovalDecision.deny(),
        new SessionNetworkGrants());
    return new ToolContext(cwd, permissions);
  }

  private static ToolContext allowAll(Path cwd) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-allow-all", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> new CommandApprovalDecision(true, request.networkHosts(),
            request.needsNetwork() && request.networkHosts().isEmpty(), request.outsidePaths()),
        new SessionNetworkGrants());
    return new ToolContext(cwd, permissions);
  }

  private static boolean isMac() {
    return System.getProperty("os.name", "").toLowerCase().contains("mac");
  }
}
