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

class PathRuleSearchTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void ignoreRulesHideExcludedPathsFromSearchAndGlob() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-ignore");
    Files.writeString(cwd.resolve(".agentcodeignore"), "hidden-token.txt\nsecret-dir/\n");
    Files.writeString(cwd.resolve("visible.txt"), "needle-visible\n");
    Files.writeString(cwd.resolve("hidden-token.txt"), "needle-hidden\n");
    Files.createDirectories(cwd.resolve("nested"));
    Files.writeString(cwd.resolve("nested").resolve("hidden-token.txt"), "needle-nested\n");
    Files.createDirectories(cwd.resolve("secret-dir"));
    Files.writeString(cwd.resolve("secret-dir").resolve("note.txt"), "needle-secret-dir\n");
    PathRuleService.defaultFor(cwd).reload(cwd);

    var tools = DefaultTools.create();
    var context = new ToolContext(cwd, new PermissionManager(cwd));
    var grep = tools.execute("grep_files",
        MAPPER.createObjectNode().put("pattern", "needle-"), context);
    var glob = tools.execute("glob_files",
        MAPPER.createObjectNode().put("pattern", "**"), context);

    assertTrue(grep.ok(), grep.output());
    assertTrue(grep.output().contains("visible.txt"), grep.output());
    assertFalse(grep.output().contains("hidden-token.txt"), grep.output());
    assertFalse(grep.output().contains("needle-hidden"), grep.output());
    assertFalse(grep.output().contains("needle-nested"), grep.output());
    assertFalse(grep.output().contains("secret-dir"), grep.output());
    assertTrue(glob.ok(), "glob failed: " + glob.output());
    assertTrue(glob.output().contains("visible.txt"), glob.output());
    assertFalse(glob.output().contains("hidden-token.txt"), glob.output());
    assertFalse(glob.output().contains("secret-dir"), glob.output());
  }
}
