package com.agentcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchEmptyResultTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void plainPipePatternReportsNoMatchAndRegexHint() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-grep-empty");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n");
    var result = DefaultTools.create().execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "先问路径|再确认 Diff"),
        context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().startsWith("没有匹配"), result.output());
    assertTrue(result.output().contains("regex"), result.output());
  }

  @Test
  void emptyGlobReportsNoMatch() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-glob-empty");
    var result = DefaultTools.create().execute("glob_files",
        MAPPER.createObjectNode().put("pattern", "**/*Missing.java"),
        context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().startsWith("没有匹配"), result.output());
  }

  private static ToolContext context(Path cwd) throws Exception {
    return new ToolContext(cwd, new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-empty-search", ".json")),
        request -> PermissionDecision.ALLOW_ONCE));
  }
}
