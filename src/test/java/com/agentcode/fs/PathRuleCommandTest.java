package com.agentcode.fs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleCommandTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void catEnvIsRefusedWithoutLeakingContent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-command");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");

    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "cat .env"),
        context(cwd));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("fake-not-a-real-secret"), result.output());
    assertFalse(result.output().contains("SECRET_TOKEN"), result.output());
    assertTrue(result.output().contains("受保护") || result.output().contains("不能"), result.output());
  }

  @Test
  void catAbsoluteEnvOutsideWorkspaceIsRefusedWithoutLeakingContent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-command-abs");
    Path outside = Files.createTempDirectory("agentcode-path-rule-command-secret");
    Path secret = outside.resolve(".env");
    Files.writeString(secret, "SECRET_TOKEN=fake-not-a-real-secret\n");

    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "cat " + secret),
        context(cwd));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("fake-not-a-real-secret"), result.output());
    assertFalse(result.output().contains("SECRET_TOKEN"), result.output());
    assertTrue(result.output().contains("受保护") || result.output().contains("不能"), result.output());
  }

  private static ToolContext context(Path cwd) throws Exception {
    return new ToolContext(cwd, new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-path-rule-command", ".json")),
        request -> PermissionDecision.ALLOW_ONCE));
  }
}
