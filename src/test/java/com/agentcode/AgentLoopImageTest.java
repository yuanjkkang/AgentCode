package com.agentcode;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopImageTest {
  private static final byte[] PNG_1X1 = new byte[] {
      (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D,
      0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
      0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte) 0xC4, (byte) 0x89, 0x00, 0x00,
      0x00, 0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, (byte) 0x9C, 0x63, 0x00, 0x01, 0x00,
      0x00, 0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, (byte) 0xB4, 0x00, 0x00, 0x00, 0x00,
      0x49, 0x45, 0x4E, 0x44, (byte) 0xAE, 0x42, 0x60, (byte) 0x82
  };

  @Test
  void readingPngKeepsConversationFreeOfBinaryAndStoresAttachmentMetadata() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-png");
    Files.write(cwd.resolve("notes.png"), PNG_1X1);
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-loop-png", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    AgentLoop loop = new AgentLoop(
        new MockModelAdapter(),
        DefaultTools.create(),
        new ToolContext(cwd, permissions).withSupportsImages(true),
        4);
    loop.setMediaAttachmentResolver(new com.agentcode.tools.MediaAttachmentResolver());

    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("read notes.png")));

    String transcript = messages.stream().map(message -> {
      if (message instanceof ChatMessage.ToolResultMessage result) return result.content();
      if (message instanceof ChatMessage.AssistantMessage assistant) return assistant.content();
      if (message instanceof ChatMessage.UserMessage user) return user.content();
      return "";
    }).reduce("", (left, right) -> left + "\n" + right);
    assertFalse(transcript.contains("PNG"), transcript);
    ChatMessage.ToolResultMessage result = messages.stream()
        .filter(ChatMessage.ToolResultMessage.class::isInstance)
        .map(ChatMessage.ToolResultMessage.class::cast)
        .findFirst()
        .orElseThrow();
    assertTrue(result.content().contains("notes.png"), result.content());
    assertFalse(result.attachments().isEmpty(), "工具结果应保留图片附件元数据");
    assertTrue(result.attachments().getFirst().bytes() == null
        || result.attachments().getFirst().bytes().length == 0,
        "会话消息只保留附件元数据");
  }
}
