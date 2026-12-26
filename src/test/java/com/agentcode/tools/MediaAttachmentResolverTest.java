package com.agentcode.tools;

import com.agentcode.core.ChatMessage;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.MediaAttachment;
import com.agentcode.tool.ToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaAttachmentResolverTest {
  @Test
  void missingImageBecomesClearErrorWithoutBinary() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-resolve-missing-png");
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-resolve-png", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    ChatMessage.ToolResultMessage original = new ChatMessage.ToolResultMessage(
        "call-1",
        "read_file",
        "Image notes.png (image/png, 12 bytes)",
        false,
        List.of(new MediaAttachment("notes.png", "image/png", 12, null)));

    List<ChatMessage> resolved = new MediaAttachmentResolver().resolve(
        List.of(original),
        new ToolContext(cwd, permissions).withSupportsImages(true));

    ChatMessage.ToolResultMessage result = (ChatMessage.ToolResultMessage) resolved.getFirst();
    assertTrue(result.isError(), result.content());
    assertTrue(result.content().contains("无法读取"), result.content());
    assertTrue(result.attachments().isEmpty(), result.content());
    assertFalse(result.content().contains("PNG"), result.content());
  }
}
