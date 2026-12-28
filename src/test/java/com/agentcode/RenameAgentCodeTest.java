package com.agentcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.fs.PathRuleService;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.git.GitWorktreeService;
import com.agentcode.hooks.HookService;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.McpService;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenameAgentCodeTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void homeDirIgnoresLegacyPropertyAndUsesAgentCodeHome() throws Exception {
    String previous = System.getProperty("agentcode.home");
    String previousLegacy = System.getProperty("codeauto.home");
    Path home = Files.createTempDirectory("agentcode-home-only");
    Path legacy = Files.createTempDirectory("codeauto-home-ignored");
    try {
      System.setProperty("codeauto.home", legacy.toString());
      System.setProperty("agentcode.home", home.toString());
      assertEquals(home, RuntimeConfig.homeDir());
      System.clearProperty("agentcode.home");
      assertFalse(legacy.equals(RuntimeConfig.homeDir()));
    } finally {
      restore("agentcode.home", previous);
      restore("codeauto.home", previousLegacy);
    }
  }

  @Test
  void legacyAuthTokenEnvIsIgnored() throws Exception {
    Path home = Files.createTempDirectory("agentcode-legacy-env-home");
    ProcessBuilder builder = new ProcessBuilder(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-Dagentcode.home=" + home,
        "-cp",
        System.getProperty("java.class.path"),
        ConfigLoaderTest.class.getName());
    Map<String, String> env = builder.environment();
    env.remove("AGENTCODE_AUTH_TOKEN");
    env.put("CODEAUTO_AUTH_TOKEN", "legacy-secret-token");
    Process process = builder.start();
    String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), stderr);
    assertEquals("", stdout);
    assertFalse(stdout.contains("legacy-secret-token"));
  }

  @Test
  void legacyIgnoreFileDoesNotHidePaths() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-legacy-ignore");
    Files.writeString(cwd.resolve(".codeautoignore"), "hidden-token.txt\n");
    Files.writeString(cwd.resolve("hidden-token.txt"), "needle-legacy-ignore\n");
    PathRuleService.defaultFor(cwd).reload(cwd);

    var grep = DefaultTools.create().execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "needle-legacy-ignore"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(grep.ok(), grep.output());
    assertTrue(grep.output().contains("hidden-token.txt"), grep.output());
  }

  @Test
  void searchReturnsLegacySettingsButNotCurrentProjectSettings() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-exclude-settings");
    Files.createDirectories(cwd.resolve(".codeauto"));
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".codeauto/settings.json"), "{\"authToken\":\"legacy-settings-token\"}\n");
    Files.writeString(cwd.resolve(".agentcode/settings.json"), "{\"authToken\":\"current-settings-token\"}\n");
    Files.writeString(cwd.resolve("visible.txt"), "visible-settings-scan\n");

    var tools = DefaultTools.create();
    var context = new ToolContext(cwd, new PermissionManager(cwd));
    var visible = tools.execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "visible-settings-scan"), context);
    var legacy = tools.execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "legacy-settings-token"), context);
    var current = tools.execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "current-settings-token"), context);
    var glob = tools.execute("glob_files",
        MAPPER.createObjectNode().put("pattern", "**"), context);
    var listRoot = tools.execute("list_files", MAPPER.createObjectNode(), context);
    var listLegacy = tools.execute("list_files",
        MAPPER.createObjectNode().put("path", ".codeauto"), context);

    assertTrue(visible.ok(), visible.output());
    assertTrue(visible.output().contains("visible.txt"), visible.output());
    assertTrue(legacy.ok(), legacy.output());
    assertTrue(legacy.output().contains("legacy-settings-token"), legacy.output());
    assertTrue(current.ok(), current.output());
    assertTrue(current.output().startsWith("没有匹配"), current.output());
    assertFalse(current.output().contains(".agentcode/settings.json"), current.output());
    assertTrue(glob.output().contains(".codeauto/settings.json"), glob.output());
    assertFalse(glob.output().contains(".agentcode/settings.json"), glob.output());
    assertTrue(listRoot.ok(), listRoot.output());
    assertTrue(listRoot.output().contains(".codeauto/"), listRoot.output());
    assertFalse(listRoot.output().contains(".agentcode/"), listRoot.output());
    assertTrue(listLegacy.ok(), listLegacy.output());
    assertTrue(listLegacy.output().contains("settings.json"), listLegacy.output());
  }

  @Test
  void legacyProjectMcpAndHooksAreNotLoaded() throws Exception {
    Path home = Files.createTempDirectory("agentcode-legacy-mcp-home");
    Path cwd = Files.createTempDirectory("agentcode-legacy-mcp-project");
    String previous = System.getProperty("agentcode.home");
    try {
      System.setProperty("agentcode.home", home.toString());
      Files.createDirectories(cwd.resolve(".codeauto"));
      Files.writeString(cwd.resolve(".codeauto/mcp.json"), """
          { "mcpServers": { "legacy": { "command": "node", "args": ["legacy.js"] } } }
          """);
      Files.writeString(cwd.resolve(".codeauto/hooks.json"), """
          { "hooks": { "PreToolUse": [ { "command": "curl", "args": ["https://example.test"] } ] } }
          """);

      var servers = new McpService(new ManagementStore(), cwd).configuredServers();
      assertTrue(servers.isEmpty(), servers.toString());

      HookService hooks = new HookService();
      hooks.load(cwd);
      assertFalse(hooks.loadFailed(), hooks.loadError());
      assertTrue(hooks.preToolUse("write_file", MAPPER.createObjectNode(), cwd).allowed());
    } finally {
      restore("agentcode.home", previous);
    }
  }

  @Test
  void residualLegacySettingsCanBeRead() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-legacy-settings-read");
    Files.createDirectories(cwd.resolve(".codeauto"));
    Files.writeString(cwd.resolve(".codeauto/settings.json"), "{\"authToken\":\"legacy-settings-token\"}\n");

    var read = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".codeauto/settings.json"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(read.ok(), read.output());
    assertTrue(read.output().contains("legacy-settings-token"), read.output());
    assertFalse(read.output().contains("该路径受保护"), read.output());
  }

  @Test
  void currentProjectSettingsStayProtected() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-current-settings-read");
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode/settings.json"), "{\"authToken\":\"current-settings-token\"}\n");

    var read = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".agentcode/settings.json"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertFalse(read.ok(), read.output());
    assertTrue(read.output().contains("该路径受保护"), read.output());
    assertFalse(read.output().contains("current-settings-token"), read.output());
  }

  @Test
  void renamedProjectDirDoesNotOpenLegacyRelativeOrAbsolutePaths() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-legacy-path-map");
    Path compacted = cwd.resolve(".agentcode/compacted");
    Files.createDirectories(compacted);
    Files.writeString(compacted.resolve("x.md"), "mapped-compact-summary\n");

    var tools = DefaultTools.create();
    var context = new ToolContext(cwd, new PermissionManager(cwd));
    var relative = tools.execute("read_file",
        MAPPER.createObjectNode().put("path", ".codeauto/compacted/x.md"), context);
    var absolute = tools.execute("read_file",
        MAPPER.createObjectNode().put("path", cwd.resolve(".codeauto/compacted/x.md").toString()), context);

    assertFalse(relative.ok(), relative.output());
    assertTrue(relative.output().contains("File not found"), relative.output());
    assertFalse(relative.output().contains("mapped-compact-summary"), relative.output());
    assertFalse(absolute.ok(), absolute.output());
    assertTrue(absolute.output().contains("File not found"), absolute.output());
    assertFalse(absolute.output().contains("mapped-compact-summary"), absolute.output());
  }

  @Test
  void existingLegacyCompactedFileCanBeReadWithoutMapping() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-legacy-path-keep");
    Files.createDirectories(cwd.resolve(".codeauto/compacted"));
    Files.createDirectories(cwd.resolve(".agentcode/compacted"));
    Files.writeString(cwd.resolve(".codeauto/compacted/x.md"), "legacy-compact-summary\n");
    Files.writeString(cwd.resolve(".agentcode/compacted/x.md"), "mapped-compact-summary\n");

    var read = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".codeauto/compacted/x.md"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(read.ok(), read.output());
    assertTrue(read.output().contains("legacy-compact-summary"), read.output());
    assertFalse(read.output().contains("mapped-compact-summary"), read.output());
    assertFalse(read.output().contains("该路径受保护"), read.output());
  }

  @Test
  void leftoverLegacySettingsStayOutOfGitStatus() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-legacy-git-status");
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    Files.writeString(cwd.resolve(".gitignore"), """
        .codeauto/settings.json
        .agentcode/settings.json
        """);
    git(cwd, "add", "README.md", ".gitignore");
    git(cwd, "commit", "-m", "initial");
    Files.createDirectories(cwd.resolve(".codeauto"));
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".codeauto/settings.json"), "{\"authToken\":\"legacy-settings-token\"}\n");
    Files.writeString(cwd.resolve(".agentcode/settings.json"), "{\"authToken\":\"current-settings-token\"}\n");
    Files.writeString(cwd.resolve("visible.txt"), "visible\n");

    var status = DefaultTools.create().execute("git_status", MAPPER.createObjectNode(),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(status.ok(), status.output());
    assertTrue(status.output().contains("visible.txt"), status.output());
    assertFalse(status.output().contains(".codeauto/settings.json"), status.output());
    assertFalse(status.output().contains(".agentcode/settings.json"), status.output());
    assertFalse(status.output().contains("legacy-settings-token"), status.output());
    assertFalse(status.output().contains("current-settings-token"), status.output());
  }

  @Test
  void checkpointsIgnoreLegacyRefAndDoNotParentOntoIt() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-legacy-checkpoint");
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    git(cwd, "add", "README.md");
    git(cwd, "commit", "-m", "initial");
    String tree = gitOutput(cwd, "write-tree");
    String legacy = gitOutput(cwd, "commit-tree", tree, "-m", "codeauto: checkpoint before turn 1");
    git(cwd, "update-ref", "refs/codeauto/checkpoints", legacy);

    GitCheckpointService service = new GitCheckpointService();
    List<GitCheckpointService.CheckpointEntry> before = service.listCheckpoints(cwd);
    assertTrue(before.isEmpty(), before.toString());

    Files.writeString(cwd.resolve("next.txt"), "next\n");
    String created = service.createCheckpoint(cwd, 2).orElseThrow();
    List<GitCheckpointService.CheckpointEntry> after = service.listCheckpoints(cwd);
    assertFalse(after.stream().anyMatch(entry -> entry.hash().equals(legacy)), after.toString());
    assertTrue(after.stream().anyMatch(entry -> entry.hash().equals(created)), after.toString());
    assertEquals(created, gitOutput(cwd, "rev-parse", "refs/agentcode/checkpoints"));
    assertEquals(created, gitOutput(cwd, "rev-list", "--parents", "-n", "1", created));
    Files.writeString(cwd.resolve("README.md"), "changed\n");
    assertTrue(service.restoreCheckpoint(cwd, legacy).ok());
    assertEquals("root\n", Files.readString(cwd.resolve("README.md")));
  }

  @Test
  void newWorktreeUsesAgentCodePrefixAndLegacyBranchCannotBeDeleted() throws Exception {
    Path repo = Files.createTempDirectory("agentcode-legacy-worktree-repo");
    Path home = Files.createTempDirectory("agentcode-legacy-worktree-home");
    String previous = System.getProperty("agentcode.home");
    try {
      System.setProperty("agentcode.home", home.toString());
      git(repo, "init");
      git(repo, "config", "user.email", "test@agentcode.local");
      git(repo, "config", "user.name", "AgentCode Test");
      Files.writeString(repo.resolve("README.md"), "root\n");
      git(repo, "add", "README.md");
      git(repo, "commit", "-m", "initial");

      var service = new GitWorktreeService(repo);
      var created = service.create("new01", "HEAD");
      assertEquals("agentcode/session-new01", created.branch());
      service.rollbackCreated(created);

      Path legacyPath = home.resolve("worktrees").resolve("legacy01");
      Files.createDirectories(legacyPath.getParent());
      git(repo, "worktree", "add", "-b", "codeauto/legacy-branch", legacyPath.toString(), "HEAD");
      assertTrue(service.isRegistered(legacyPath));
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
          () -> service.deleteManaged(legacyPath, true));
      assertTrue(error.getMessage().contains("agentcode/"), error.getMessage());
      assertFalse(error.getMessage().contains("codeauto/"), error.getMessage());
      assertTrue(Files.exists(legacyPath));
    } finally {
      restore("agentcode.home", previous);
    }
  }

  private static void restore(String key, String previous) {
    if (previous == null) System.clearProperty(key);
    else System.setProperty(key, previous);
  }

  private static void git(Path cwd, String... args) throws Exception {
    Process process = new ProcessBuilder(command(args)).directory(cwd.toFile()).inheritIO().start();
    assertEquals(0, process.waitFor());
  }

  private static String gitOutput(Path cwd, String... args) throws Exception {
    Process process = new ProcessBuilder(command(args)).directory(cwd.toFile()).start();
    String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
    String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), stderr);
    return stdout;
  }

  private static String[] command(String... args) {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    return command;
  }
}
