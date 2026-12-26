package com.agentcode.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.ChatMessage;
import com.agentcode.tool.MediaAttachment;
import com.agentcode.tool.ToolRegistry;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnthropicModelAdapterImageTest {
  @Test
  void imageAttachmentBecomesImageBlockWhenModelCanSeeImages() {
    AnthropicModelAdapter adapter = adapter();
    byte[] png = "fake-png-bytes".getBytes(StandardCharsets.UTF_8);
    ChatMessage.ToolResultMessage result = new ChatMessage.ToolResultMessage(
        "call-1",
        "read_file",
        "Image notes.png (image/png, 14 bytes)",
        false,
        List.of(new MediaAttachment("notes.png", "image/png", 14, png)));

    JsonNode body = adapter.requestBody(List.of(
        new ChatMessage.UserMessage("look at the screenshot"),
        new ChatMessage.AssistantToolCallMessage("call-1", "read_file",
            new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("path", "notes.png")),
        result));

    JsonNode content = body.path("messages").get(2).path("content").get(0).path("content");
    assertTrue(content.isArray(), body.toString());
    assertEquals("text", content.get(0).path("type").asText());
    assertTrue(content.get(0).path("text").asText().contains("notes.png"), body.toString());
    assertEquals("image", content.get(1).path("type").asText());
    assertEquals("image/png", content.get(1).path("source").path("media_type").asText());
    assertEquals(Base64.getEncoder().encodeToString(png), content.get(1).path("source").path("data").asText());
    assertFalse(body.toString().contains("fake-png-bytes"), body.toString());
  }

  @Test
  void modelThatCannotSeeImagesDoesNotSendImageBlocks() {
    AnthropicModelAdapter adapter = adapter();
    adapter.setSupportsImages(false);
    ChatMessage.ToolResultMessage result = new ChatMessage.ToolResultMessage(
        "call-1",
        "read_file",
        "Image notes.png (image/png, 14 bytes)",
        false,
        List.of(new MediaAttachment("notes.png", "image/png", 14, "abc".getBytes(StandardCharsets.UTF_8))));

    JsonNode body = adapter.requestBody(List.of(
        new ChatMessage.UserMessage("look"),
        result));

    String json = body.toString();
    assertFalse(json.contains("\"type\":\"image\""), json);
    assertTrue(json.contains("当前模型不能看图") || json.contains("Image notes.png"), json);
  }

  @Test
  void unrelatedInvalidErrorIsNotTreatedAsImageRejection() {
    assertFalse(AnthropicModelAdapter.rejectsImages(
        "{\"error\":{\"message\":\"invalid request: max_tokens is invalid\"}}"));
    assertFalse(AnthropicModelAdapter.rejectsImages(
        "{\"error\":{\"message\":\"invalid image block: source.data is required\"}}"));
    assertFalse(AnthropicModelAdapter.rejectsImages(
        "{\"error\":{\"message\":\"cannot decode image\"}}"));
    assertTrue(AnthropicModelAdapter.rejectsImages(
        "{\"error\":{\"message\":\"This model does not support image input\"}}"));
    assertTrue(AnthropicModelAdapter.rejectsImages(
        "{\"error\":{\"message\":\"image input is not supported\"}}"));
  }

  @Test
  void imageRejectionDoesNotDisableSharedAdapterVision() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/messages", exchange -> {
      byte[] body = "{\"error\":{\"message\":\"This model does not support image input\"}}"
          .getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(400, body.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(body);
      }
    });
    server.start();
    try {
      RuntimeConfig config = RuntimeConfig.DEFAULTS
          .withModel("claude-test")
          .withBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
          .withAuthToken("test-token");
      AnthropicModelAdapter adapter = new AnthropicModelAdapter(config, new ToolRegistry(List.of()));
      try {
        adapter.next(List.of(new ChatMessage.UserMessage("look")));
      } catch (IllegalStateException error) {
        assertTrue(error.getMessage().contains("看图失败，不是文件损坏"), error.getMessage());
      }
      assertTrue(adapter.supportsImages(), "一次图片拒绝不能改掉共享适配器的看图能力");
    } finally {
      server.stop(0);
    }
  }

  private static AnthropicModelAdapter adapter() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel("claude-test")
        .withBaseUrl("https://example.test")
        .withAuthToken("test-token");
    return new AnthropicModelAdapter(config, new ToolRegistry(List.of()));
  }
}
