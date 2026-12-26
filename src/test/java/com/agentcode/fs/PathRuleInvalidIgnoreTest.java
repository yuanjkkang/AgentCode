package com.agentcode.fs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.AcceptingFileReviewPrompt;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleInvalidIgnoreTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void corruptIgnoreFileDeniesReadAndWriteAndReportsInvalidLine() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-path-rule-invalid");
    Files.writeString(cwd.resolve("note.txt"), "keep-me\n");
    Files.writeString(cwd.resolve(".agentcodeignore"), "ok-rule\n[\n");
    PathRuleService.defaultFor(cwd).reload(cwd);

    var tools = DefaultTools.create();
    var context = new ToolContext(cwd, allowingPermissions(cwd))
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE);
    var read = tools.execute("read_file", MAPPER.createObjectNode().put("path", "note.txt"), context);
    var write = tools.execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), context);

    assertFalse(read.ok(), read.output());
    assertTrue(read.output().contains("第 2 行"), read.output());
    assertFalse(read.output().contains("keep-me"), read.output());
    assertFalse(write.ok(), write.output());
    assertTrue(write.output().contains("第 2 行"), write.output());
    assertEquals("keep-me\n", Files.readString(cwd.resolve("note.txt")));
  }

  private static PermissionManager allowingPermissions(Path cwd) throws Exception {
    return new PermissionManager(cwd,
        new com.agentcode.permissions.PermissionStore(Files.createTempFile("permissions-invalid-ignore", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE);
  }
}
