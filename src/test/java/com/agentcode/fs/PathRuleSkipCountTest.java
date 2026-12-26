package com.agentcode.fs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleSkipCountTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void grepSkippingEnvReportsCountWithoutPathOrContent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-skip");
    Files.writeString(cwd.resolve("visible.txt"), "needle-visible\n");
    Files.writeString(cwd.resolve(".env"), "needle-secret-value\n");

    var result = DefaultTools.create().execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "needle-"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("visible.txt"), result.output());
    assertTrue(result.output().contains("跳过 1"), result.output());
    assertFalse(result.output().contains(".env"), result.output());
    assertFalse(result.output().contains("needle-secret-value"), result.output());
  }
}
