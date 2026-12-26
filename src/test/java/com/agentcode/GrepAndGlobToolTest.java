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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrepAndGlobToolTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void substringSearchStillFindsPlainText() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-grep-plain");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n");
    var result = DefaultTools.create().execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "class App"),
        context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("App.java:1:"), result.output());
  }

  @Test
  void regexSearchMatchesAndInvalidRegexFails() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-grep-regex");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n");
    var tools = DefaultTools.create();
    var matched = tools.execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "class\\s+App").put("regex", true),
        context(cwd));
    assertTrue(matched.ok(), matched.output());
    assertTrue(matched.output().contains("App.java:1:"), matched.output());

    var invalid = tools.execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "[").put("regex", true),
        context(cwd));
    assertFalse(invalid.ok());
    assertTrue(invalid.output().toLowerCase().contains("invalid regex"), invalid.output());
  }

  @Test
  void globLimitsSearchToMatchingFiles() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-grep-glob");
    Files.writeString(cwd.resolve("App.java"), "needle\n");
    Files.writeString(cwd.resolve("notes.txt"), "needle\n");
    var result = DefaultTools.create().execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "needle").put("glob", "*.java"),
        context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("App.java:1:"), result.output());
    assertFalse(result.output().contains("notes.txt"), result.output());
  }

  @Test
  void globFilesFindsTestClasses() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-glob-files");
    Files.createDirectories(cwd.resolve("src/test"));
    Files.writeString(cwd.resolve("src/test/AppTest.java"), "class AppTest {}\n");
    Files.writeString(cwd.resolve("src/App.java"), "class App {}\n");
    var result = DefaultTools.create().execute("glob_files",
        MAPPER.createObjectNode().put("pattern", "**/*Test.java"),
        context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("src/test/AppTest.java"), result.output());
    assertFalse(result.output().contains("src/App.java"), result.output());
  }

  @Test
  void grepStopsAtMaxResultsAndMarksTruncation() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-grep-limit");
    Files.writeString(cwd.resolve("hits.txt"), "hit\nhit\nhit\n");
    var result = DefaultTools.create().execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "hit").put("maxResults", 2),
        context(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("[truncated: maxResults=2]"), result.output());
    assertEquals(2, result.output().lines().filter(line -> line.contains("hits.txt:")).count());
  }

  private static ToolContext context(Path cwd) throws Exception {
    return new ToolContext(cwd, new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-grep-glob", ".json")),
        request -> PermissionDecision.ALLOW_ONCE));
  }
}
