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

class PathRuleReadTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void defaultReadFileCannotReturnEnvContents() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-env");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".env"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("fake-not-a-real-secret"), result.output());
    assertFalse(result.output().contains("SECRET_TOKEN"), result.output());
  }

  @Test
  void envExampleCanBeRead() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-env-example");
    Files.writeString(cwd.resolve(".env.example"), "API_BASE=https://example.test\n");

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".env.example"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("API_BASE=https://example.test"), result.output());
  }
}
