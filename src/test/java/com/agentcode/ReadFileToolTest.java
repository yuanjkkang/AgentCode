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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadFileToolTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void missingFileReturnsToolErrorInsteadOfThrowing() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-missing");
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-read-file", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "missing.txt"),
        new ToolContext(cwd, permissions));

    assertFalse(result.ok());
    assertTrue(result.output().contains("File not found"), result.output());
  }

  @Test
  void smallFileReturnsNumberedLines() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-small");
    Files.writeString(cwd.resolve("hello.txt"), "alpha\nbeta\n");
    PermissionManager permissions = readablePermissions(cwd);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "hello.txt"),
        new ToolContext(cwd, permissions));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("1|alpha"), result.output());
    assertTrue(result.output().contains("2|beta"), result.output());
  }

  @Test
  void largeFileDefaultsToFirstThousandNumberedLines() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-large");
    StringBuilder content = new StringBuilder();
    for (int i = 1; i <= 1050; i++) {
      if (i > 1) content.append('\n');
      content.append("line-").append(i);
    }
    Files.writeString(cwd.resolve("large.txt"), content.toString());
    PermissionManager permissions = readablePermissions(cwd);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "large.txt"),
        new ToolContext(cwd, permissions));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("1|line-1"), result.output());
    assertTrue(result.output().contains("1000|line-1000"), result.output());
    assertFalse(result.output().contains("1001|line-1001"), result.output());
    assertTrue(result.output().contains("startLine=1001"), result.output());
  }

  @Test
  void explicitRangeReturnsRequestedNumberedLines() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-range");
    Files.writeString(cwd.resolve("range.txt"), "a\nb\nc\nd\n");
    PermissionManager permissions = readablePermissions(cwd);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "range.txt").put("startLine", 2).put("limit", 2),
        new ToolContext(cwd, permissions));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("2|b"), result.output());
    assertTrue(result.output().contains("3|c"), result.output());
    assertFalse(result.output().contains("1|a"), result.output());
    assertFalse(result.output().contains("4|d"), result.output());
  }

  @Test
  void invalidStartLineReturnsError() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-invalid");
    Files.writeString(cwd.resolve("hello.txt"), "alpha\n");
    PermissionManager permissions = readablePermissions(cwd);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("startLine", 0),
        new ToolContext(cwd, permissions));

    assertFalse(result.ok());
    assertTrue(result.output().contains("startLine"), result.output());
  }

  @Test
  void imageReadExplainsModelCannotSeeImages() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-image");
    Files.write(cwd.resolve("notes.png"), new byte[] {1, 2, 3, 4});
    PermissionManager permissions = readablePermissions(cwd);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "notes.png"),
        new ToolContext(cwd, permissions));

    assertFalse(result.ok());
    assertTrue(result.output().contains("当前模型不能看图"), result.output());
    assertFalse(result.output().contains("损坏"), result.output());
  }

  @Test
  void unreadablePathDoesNotLeakFileContent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-file-denied");
    Path outside = Files.createTempDirectory("agentcode-read-file-outside");
    Files.writeString(outside.resolve("secret.txt"), "classified");
    PermissionManager permissions = readablePermissions(cwd);

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", outside.resolve("secret.txt").toString()),
        new ToolContext(cwd, permissions));

    assertFalse(result.ok());
    assertFalse(result.output().contains("classified"), result.output());
  }

  private static PermissionManager readablePermissions(Path cwd) throws Exception {
    return new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-read-file-small", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
  }
}
