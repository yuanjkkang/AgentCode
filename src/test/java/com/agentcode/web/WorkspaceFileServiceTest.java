package com.agentcode.web;

import com.agentcode.core.ChatMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceFileServiceTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void collectsTouchedWorkspaceFilesAndRejectsTraversal() throws Exception {
    var root = Files.createTempDirectory("agentcode-web-files");
    Files.writeString(root.resolve("inside.txt"), "hello");
    Files.writeString(root.resolve("older.txt"), "old");
    var input = MAPPER.createObjectNode().put("path", "inside.txt");
    var older = MAPPER.createObjectNode().put("path", "older.txt");
    var outside = MAPPER.createObjectNode().put("path", "../outside.txt");
    var messages = List.<ChatMessage>of(
        new ChatMessage.AssistantToolCallMessage("0", "write_file", older),
        new ChatMessage.UserMessage("start the current turn"),
        new ChatMessage.AssistantToolCallMessage("1", "write_file", input),
        new ChatMessage.AssistantToolCallMessage("2", "edit_file", outside));

    var files = WorkspaceFileService.collect(root, messages, List.of());
    assertEquals(1, files.size());
    assertEquals("inside.txt", files.getFirst().path());
    assertEquals("hello", WorkspaceFileService.readText(root, "inside.txt"));
    assertThrows(IllegalArgumentException.class,
        () -> WorkspaceFileService.readText(root, "../outside.txt"));
  }

  @Test
  void previewRejectsEnvWithoutLeakingContent() throws Exception {
    var root = Files.createTempDirectory("agentcode-web-files-env");
    Files.writeString(root.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");
    var error = assertThrows(IllegalArgumentException.class,
        () -> WorkspaceFileService.readText(root, ".env"));
    assertFalse(error.getMessage().contains("fake-not-a-real-secret"));
    assertFalse(error.getMessage().contains("SECRET_TOKEN"));
  }

  @Test
  void previewCanOpenLeftoverLegacySettings() throws Exception {
    var root = Files.createTempDirectory("agentcode-web-files-legacy");
    Files.createDirectories(root.resolve(".codeauto"));
    Files.writeString(root.resolve(".codeauto/settings.json"),
        "{\"authToken\":\"legacy-settings-token\"}\n");

    String preview = WorkspaceFileService.readText(root, ".codeauto/settings.json");
    assertTrue(preview.contains("legacy-settings-token"), preview);
  }
}
