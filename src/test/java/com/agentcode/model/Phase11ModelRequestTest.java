package com.agentcode.model;

import static org.junit.jupiter.api.Assertions.*;

import com.agentcode.command.EffortCommands;
import com.agentcode.config.ConfigLoader;
import com.agentcode.config.ModelProtocol;
import com.agentcode.config.EffortFallbackState;
import com.agentcode.config.ReasoningEffort;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ProviderUsage;
import com.agentcode.mode.ModeController;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase11ModelRequestTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final List<ChatMessage> ASK = List.of(new ChatMessage.UserMessage("处理一下"));
  private static final String OPENAI_OK = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n";
  private static final String ANTHROPIC_OK = "data: {\"type\":\"content_block_start\",\"index\":0,"
      + "\"content_block\":{\"type\":\"text\",\"text\":\"ok\"}}\n\n";

  @TempDir Path temp;
  private HttpServer server;
  private final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
  private final List<String> notices = new ArrayList<>();
  private final AgentLoopListener listener = new AgentLoopListener() {
    @Override public void onModelNotice(String content) { notices.add(content); }
  };
  private volatile Function<JsonNode, String> reject = body -> null;
  private volatile String success = OPENAI_OK;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      JsonNode body = MAPPER.readTree(exchange.getRequestBody());
      bodies.add(body);
      String error = reject.apply(body);
      byte[] bytes = (error == null ? success : error).getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", error == null ? "text/event-stream" : "application/json");
      exchange.sendResponseHeaders(error == null ? 200 : 400, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
  }

  @AfterEach
  void stop() { server.stop(0); }

  private RuntimeConfig config() {
    return RuntimeConfig.DEFAULTS.withModel("test-model").withAuthToken("test-token").withMaxRetries(0)
        .withBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
  }

  private OpenAiModelAdapter openAi() {
    success = OPENAI_OK;
    return new OpenAiModelAdapter(config().withProtocol(ModelProtocol.OPENAI), new ToolRegistry(List.of()));
  }

  private AnthropicModelAdapter anthropic() {
    success = ANTHROPIC_OK;
    return new AnthropicModelAdapter(config(), new ToolRegistry(List.of()));
  }

  private AgentStep send(ModelAdapter adapter, ModelCallOptions options) throws Exception {
    return adapter.next(ASK, listener, List.of(), options);
  }

  @Test
  void t1BothProtocolsCarryConstraintsFirst() throws Exception {
    ToolContext context = new ToolContext(temp, new PermissionManager(temp)).withModeController(new ModeController());
    List<ChatMessage> input = List.of(new ChatMessage.SystemMessage("sys"), ASK.getFirst());
    new AgentLoop(openAi(), new ToolRegistry(List.of()), context, 2).runTurn(input);
    JsonNode messages = bodies.getLast().path("messages");
    assertEquals(2, messages.size());
    assertTrue(messages.get(0).toString().contains("Current constraints"), messages.toString());
    assertEquals("user", messages.get(1).path("role").asText());

    new AgentLoop(anthropic(), new ToolRegistry(List.of()), context, 2).runTurn(input);
    assertTrue(bodies.getLast().path("system").toString().contains("Current constraints"));
    assertEquals(1, bodies.getLast().path("messages").size());
  }

  @Test
  void t8EffortFieldAndFallbackForBothProtocols() throws Exception {
    for (boolean openai : new boolean[] {true, false}) {
      ModelAdapter adapter = openai ? openAi() : anthropic();
      String field = openai ? "reasoning_effort" : "output_config";
      String pointer = openai ? "/reasoning_effort" : "/output_config/effort";
      bodies.clear();
      notices.clear();
      reject = body -> null;
      send(adapter, ModelCallOptions.NONE);
      assertFalse(bodies.getLast().has(field));
      send(adapter, new ModelCallOptions(ReasoningEffort.HIGH, ReasoningEffort.HIGH, null));
      assertEquals("high", bodies.getLast().at(pointer).asText());

      reject = body -> body.has(field) ? "{\"error\":\"Unsupported parameter: " + field + "\"}" : null;
      bodies.clear();
      ModelCallOptions options = new ModelCallOptions(ReasoningEffort.LOW, ReasoningEffort.AUTO, new EffortFallbackState());
      send(adapter, options);
      send(adapter, options);
      assertEquals(3, bodies.size());
      assertFalse(bodies.get(2).has(field));
      assertEquals(List.of(OptionalRequestFields.EFFORT_UNSUPPORTED), notices);

      // 另一个会话或另一个档位会重新尝试。
      send(adapter, new ModelCallOptions(ReasoningEffort.LOW, ReasoningEffort.AUTO, new EffortFallbackState()));
      send(adapter, new ModelCallOptions(ReasoningEffort.MEDIUM, ReasoningEffort.MEDIUM, options.fallback()));
      assertEquals(7, bodies.size());
      assertEquals(3, notices.size());

      reject = body -> "{\"error\":\"bad messages\"}";
      assertThrows(Exception.class, () -> send(adapter, new ModelCallOptions(ReasoningEffort.LOW, ReasoningEffort.LOW, null)));
    }
  }

  @Test
  void t8ConfigPersistenceAndCommand() throws Exception {
    String previous = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", temp.resolve("home").toString());
    try {
      Path project = Files.createDirectories(temp.resolve("ws/.agentcode"));
      Path cwd = project.getParent();
      Files.writeString(project.resolve("settings.json"),
          "{\"reasoningEffort\":\"high\",\"roles\":{\"explore\":{\"model\":\"fast\"}}}");
      RuntimeConfig loaded = new ConfigLoader().load(cwd);
      assertEquals(ReasoningEffort.HIGH, loaded.withModel("other").reasoningEffort());
      assertEquals(ReasoningEffort.HIGH, loaded.merge(RuntimeConfig.DEFAULTS).reasoningEffort());
      assertTrue(ConfigLoader.projectDefinesExploreRole(cwd));

      var result = EffortCommands.handle("/effort default", loaded);
      assertNull(EffortCommands.handle("/effort turbo", loaded).updatedConfig());
      assertTrue(EffortCommands.handle("/effort", loaded).message().contains("high"));
      ConfigLoader.writeUserSettings(result.updatedConfig().withRoles(RoleModelSettings.NONE.withExplore(RoleModelConfig.SESSION)));
      RuntimeConfig reloaded = new ConfigLoader().load(cwd);
      assertEquals(ReasoningEffort.DEFAULT, reloaded.reasoningEffort());
      assertFalse(reloaded.roles().explore().configured());
      assertTrue(reloaded.roles().explore().useSessionModel());

      Files.writeString(project.resolve("settings.json"), "{\"reasoningEffort\":\"turbo\"}");
      Exception error = assertThrows(Exception.class, () -> new ConfigLoader().load(cwd));
      assertTrue(error.getMessage().contains("default、low、medium、high、auto"), error.getMessage());
    } finally {
      if (previous == null) System.clearProperty("agentcode.home");
      else System.setProperty("agentcode.home", previous);
    }
  }

  private ProviderUsage usage(ModelAdapter adapter, String usage) throws Exception {
    success = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}],\"usage\":null}\n\n"
        + "data: {\"choices\":[],\"usage\":" + usage + "}\n\n"
        + "data: {\"choices\":[],\"usage\":null}\n\ndata: [DONE]\n\n";
    return ((AgentStep.AssistantStep) send(adapter, ModelCallOptions.NONE)).usage();
  }

  @Test
  void t10OpenAiUsageAndCache() throws Exception {
    OpenAiModelAdapter adapter = openAi();
    String base = "{\"prompt_tokens\":100,\"completion_tokens\":10,";
    ProviderUsage usage = usage(adapter, base + "\"prompt_tokens_details\":{\"cached_tokens\":80}}");
    assertTrue(bodies.getLast().at("/stream_options/include_usage").asBoolean());
    assertEquals(100, usage.inputTokens());
    assertEquals(80, usage.cacheReadInputTokens());
    assertEquals(70, usage(adapter, base + "\"prompt_cache_hit_tokens\":70}").cacheReadInputTokens());
    assertEquals(60, usage(adapter, base + "\"cached_tokens\":60}").cacheReadInputTokens());

    bodies.clear();
    reject = body -> body.has("stream_options") ? "{\"error\":\"unknown field stream_options\"}" : null;
    send(adapter, ModelCallOptions.NONE);
    send(adapter, ModelCallOptions.NONE);
    assertEquals(3, bodies.size());
    assertFalse(bodies.get(2).has("stream_options"));
  }
}
