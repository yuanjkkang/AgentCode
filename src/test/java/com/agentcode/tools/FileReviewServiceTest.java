package com.agentcode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.AcceptingFileReviewPrompt;
import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewPrompt;
import com.agentcode.tool.ToolContext;
import com.agentcode.undo.UndoStore;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileReviewServiceTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void defaultContextRejectsWriteAndLeavesFileUnchanged() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-review-default-reject");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"),
        new ToolContext(cwd, allowingPermissions(cwd)));

    assertFalse(result.ok(), result.output());
    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(new UndoStore(cwd).list(false).isEmpty());
  }

  @Test
  void acceptedReviewWritesFileAndKeepsDiffInResult() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-review-accept");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"),
        new ToolContext(cwd, allowingPermissions(cwd)).withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE));

    assertTrue(result.ok(), result.output());
    assertEquals("after", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(result.output().contains("---"), result.output());
  }

  @Test
  void rejectedReviewKeepsFileAndReturnsFeedback() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-review-reject");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    FileReviewPrompt reject = request -> FileReviewDecision.reject("keep original");
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"),
        new ToolContext(cwd, allowingPermissions(cwd)).withFileReviewPrompt(reject));

    assertFalse(result.ok(), result.output());
    assertTrue(result.output().contains("keep original"), result.output());
    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
    assertTrue(new UndoStore(cwd).list(false).isEmpty());
  }

  @Test
  void deniedPathDoesNotAskForDiffReview() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-review-denied-path");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    boolean[] asked = {false};
    FileReviewPrompt prompt = request -> {
      asked[0] = true;
      return FileReviewDecision.accept();
    };
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-review-deny", ".json")),
        request -> PermissionDecision.DENY_ONCE);
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"),
        new ToolContext(cwd, permissions).withFileReviewPrompt(prompt));

    assertFalse(result.ok(), result.output());
    assertFalse(asked[0]);
    assertEquals("before", Files.readString(cwd.resolve("hello.txt")));
  }

  @Test
  void changedFileDuringReviewIsNotOverwritten() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-review-stale");
    Path file = cwd.resolve("hello.txt");
    Files.writeString(file, "before");
    FileReviewPrompt prompt = request -> {
      try {
        Files.writeString(file, "changed during review");
      } catch (Exception error) {
        throw new IllegalStateException(error);
      }
      return FileReviewDecision.accept();
    };
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"),
        new ToolContext(cwd, allowingPermissions(cwd)).withFileReviewPrompt(prompt));

    assertFalse(result.ok(), result.output());
    assertEquals("changed during review", Files.readString(file));
    assertTrue(new UndoStore(cwd).list(false).isEmpty());
  }

  @Test
  void writeOutsideWorkspaceIsRejected() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-write-outside-root");
    Path outside = Files.createTempDirectory("agentcode-write-outside-target");
    Path secret = outside.resolve("secret.txt");
    Files.writeString(secret, "classified");
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", secret.toString()).put("content", "leaked"),
        new ToolContext(cwd, allowingPermissions(cwd)).withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE));

    assertFalse(result.ok(), result.output());
    assertEquals("classified", Files.readString(secret));
  }

  private static PermissionManager allowingPermissions(Path root) throws Exception {
    return new PermissionManager(root, new PermissionStore(Files.createTempFile("permissions-review", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
  }
}
