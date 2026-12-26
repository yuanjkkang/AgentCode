package com.agentcode.model;

import com.agentcode.config.ModelProtocol;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.tool.MediaAttachment;
import com.agentcode.tool.ToolRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiModelAdapterTest {
  @Test
  void requestGoesToChatCompletionsAndParsesText() throws Exception {
    AtomicReference<String> path = new AtomicReference<>();
    AtomicReference<String> auth = new AtomicReference<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      path.set(exchange.getRequestURI().getPath());
      auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
      byte[] body = """
          {"choices":[{"message":{"role":"assistant","content":"hello openai"}}],"usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}
          """.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(body);
      }
    });
    server.start();
    try {
      OpenAiModelAdapter adapter = adapter(server, false);
      AgentStep step = adapter.next(List.of(new ChatMessage.UserMessage("hi")));

      assertEquals("/v1/chat/completions", path.get());
      assertEquals("Bearer test-token", auth.get());
      AgentStep.AssistantStep assistant = assertInstanceOf(AgentStep.AssistantStep.class, step);
      assertEquals("hello openai", assistant.content());
      assertEquals("openai", assistant.usage().source());
      assertEquals(5, assistant.usage().totalTokens());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void missingUsageIsMarkedUnknown() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      byte[] body = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"no usage\"}}]}"
          .getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(body);
      }
    });
    server.start();
    try {
      AgentStep step = adapter(server, false).next(List.of(new ChatMessage.UserMessage("hi")));
      AgentStep.AssistantStep assistant = assertInstanceOf(AgentStep.AssistantStep.class, step);
      assertEquals("unknown", assistant.usage().source());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void toolCallsAreParsedFromOpenAiFormat() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      byte[] body = """
          {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"list_files","arguments":"{}"}}]}}]}
          """.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(body);
      }
    });
    server.start();
    try {
      AgentStep step = adapter(server, false).next(List.of(new ChatMessage.UserMessage("list")));
      AgentStep.ToolCallsStep calls = assertInstanceOf(AgentStep.ToolCallsStep.class, step);
      assertEquals("list_files", calls.calls().getFirst().toolName());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void defaultAdapterDoesNotSendImages() {
    OpenAiModelAdapter adapter = new OpenAiModelAdapter(
        RuntimeConfig.DEFAULTS.withModel("gpt-test").withProtocol(ModelProtocol.OPENAI)
            .withBaseUrl("https://example.test").withAuthToken("test-token"),
        new ToolRegistry(List.of()));
    byte[] png = "fake-png".getBytes(StandardCharsets.UTF_8);
    JsonNode body = adapter.requestBody(List.of(
        new ChatMessage.UserMessage("look"),
        new ChatMessage.ToolResultMessage("call-1", "read_file", "Image notes.png", false,
            List.of(new MediaAttachment("notes.png", "image/png", png.length, png)))));

    assertTrue(body.toString().contains("当前模型不能看图"), body.toString());
    assertFalse(body.toString().contains("image_url"), body.toString());
    assertFalse(adapter.supportsImages());
  }

  @Test
  void openedVisionStillExplainsImageRejection() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      byte[] body = "{\"error\":{\"message\":\"This model does not support image input\"}}"
          .getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(400, body.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(body);
      }
    });
    server.start();
    try {
      OpenAiModelAdapter adapter = adapter(server, true);
      IllegalStateException error = org.junit.jupiter.api.Assertions.assertThrows(
          IllegalStateException.class,
          () -> adapter.next(List.of(new ChatMessage.UserMessage("look"))));
      assertTrue(error.getMessage().contains("看图失败，不是文件损坏"), error.getMessage());
      assertTrue(error.getMessage().contains("关闭看图或更换模型"), error.getMessage());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void streamingListenerReceivesTextDeltas() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      byte[] body = """
          data: {"choices":[{"delta":{"content":"hel"}}]}

          data: {"choices":[{"delta":{"content":"lo"}}]}

          data: [DONE]

          """.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(body);
      }
    });
    server.start();
    try {
      StringBuilder deltas = new StringBuilder();
      AgentStep step = adapter(server, false).next(
          List.of(new ChatMessage.UserMessage("hi")),
          new AgentLoopListener() {
            @Override
            public void onAssistantDelta(String delta) {
              deltas.append(delta);
            }
          });
      AgentStep.AssistantStep assistant = assertInstanceOf(AgentStep.AssistantStep.class, step);
      assertEquals("hello", assistant.content());
      assertEquals("hello", deltas.toString());
    } finally {
      server.stop(0);
    }
  }

  private static OpenAiModelAdapter adapter(HttpServer server, boolean images) {
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel("gpt-test")
        .withProtocol(ModelProtocol.OPENAI)
        .withBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
        .withAuthToken("test-token")
        .withMaxRetries(0)
        .withOpenaiSupportsImages(images);
    return new OpenAiModelAdapter(config, new ToolRegistry(List.of()));
  }
}
