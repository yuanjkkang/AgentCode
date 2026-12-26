package com.agentcode;

import com.agentcode.core.ChatMessage;
import com.agentcode.session.SessionStore;
import com.agentcode.tool.MediaAttachment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionStoreImageTest {
  @Test
  void imageAttachmentMetadataIsPersistedWithoutBinary() throws Exception {
    java.nio.file.Path temp = Files.createTempDirectory("agentcode-session-image");
    java.nio.file.Path home = Files.createTempDirectory("agentcode-home-image");
    System.setProperty("agentcode.home", home.toString());
    SessionStore store = new SessionStore(temp);
    byte[] png = "secret-png-bytes".getBytes(StandardCharsets.UTF_8);

    store.save("img1", List.of(new ChatMessage.ToolResultMessage(
        "call-1",
        "read_file",
        "Image notes.png (image/png, 16 bytes)",
        false,
        List.of(new MediaAttachment("notes.png", "image/png", 16, png)))), 0);

    String raw = readSavedSession(home);
    assertFalse(raw.contains("secret-png-bytes"), raw);
    assertFalse(raw.contains("c2VjcmV0LXBuZy1ieXRlcw=="), raw);

    ChatMessage.ToolResultMessage loaded = (ChatMessage.ToolResultMessage) store.load("img1").getFirst();
    assertEquals("notes.png", loaded.attachments().getFirst().path());
    assertEquals("image/png", loaded.attachments().getFirst().mediaType());
    assertEquals(16, loaded.attachments().getFirst().size());
    assertTrue(loaded.attachments().getFirst().bytes() == null
        || loaded.attachments().getFirst().bytes().length == 0);
  }

  @Test
  void oldToolResultWithoutAttachmentsLoadsAsEmptyList() throws Exception {
    java.nio.file.Path temp = Files.createTempDirectory("agentcode-session-image-old");
    java.nio.file.Path home = Files.createTempDirectory("agentcode-home-image-old");
    System.setProperty("agentcode.home", home.toString());
    SessionStore store = new SessionStore(temp);
    store.save("old1", List.of(new ChatMessage.ToolResultMessage("call-1", "read_file", "1|hello", false)), 0);

    ChatMessage.ToolResultMessage loaded = (ChatMessage.ToolResultMessage) store.load("old1").getFirst();
    assertTrue(loaded.attachments().isEmpty());
    assertEquals("1|hello", loaded.content());
  }

  private static String readSavedSession(java.nio.file.Path home) throws Exception {
    try (var paths = Files.walk(home)) {
      java.nio.file.Path file = paths
          .filter(path -> path.getFileName().toString().endsWith(".jsonl"))
          .findFirst()
          .orElseThrow();
      return Files.readString(file);
    }
  }
}
