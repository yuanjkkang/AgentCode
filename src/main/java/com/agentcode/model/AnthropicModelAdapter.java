package com.agentcode.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ProviderUsage;
import com.agentcode.core.ToolCall;
import com.agentcode.tool.MediaAttachment;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

public class AnthropicModelAdapter implements ModelAdapter {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final RuntimeConfig config;
  private final ToolRegistry tools;
  private final HttpClient client;
  private boolean supportsImages = true;

  public AnthropicModelAdapter(RuntimeConfig config, ToolRegistry tools) {
    this.config = config;
    this.tools = tools;
    this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
  }

  @Override
  public boolean supportsImages() {
    return supportsImages;
  }

  /** 测试用：显式关闭或打开看图能力。生产路径不因单次 API 拒绝改写共享适配器。 */
  public void setSupportsImages(boolean supportsImages) {
    this.supportsImages = supportsImages;
  }

  /** 按当前消息构造请求体，不发网络。 */
  public ObjectNode requestBody(List<ChatMessage> messages) {
    return buildRequestBody(messages);
  }

  @Override
  public AgentStep next(List<ChatMessage> messages) throws Exception {
    ObjectNode body = buildRequestBody(messages);
    HttpResponse<String> response = sendWithRetry(body);
    JsonNode json = MAPPER.readTree(response.body());
    return parseStep(json);
  }

  @Override
  public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) throws Exception {
    return next(messages, listener, tools.list());
  }

  @Override
  public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
      List<ToolDefinition> visibleTools) throws Exception {
    return next(messages, listener, visibleTools, ModelCallOptions.NONE);
  }

  @Override
  public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
      List<ToolDefinition> visibleTools, ModelCallOptions options) throws Exception {
    ModelCallOptions resolved = options == null ? ModelCallOptions.NONE : options;
    ObjectNode body = buildRequestBody(messages, visibleTools);
    body.put("stream", true);
    if (OptionalRequestFields.shouldSendEffort(this, resolved)) {
      body.putObject("output_config").put("effort", resolved.effort().protocolValue());
    }
    return sendStreaming(body, listener == null ? AgentLoopListener.NOOP : listener, resolved);
  }

  private ObjectNode buildRequestBody(List<ChatMessage> messages) {
    return buildRequestBody(messages, tools.list());
  }

  private ObjectNode buildRequestBody(List<ChatMessage> messages, List<ToolDefinition> visibleTools) {
    if (config.baseUrl() == null || config.baseUrl().isBlank()) {
      throw new IllegalStateException("未配置模型服务地址。请设置 AGENTCODE_BASE_URL，或写入 ~/.agentcode/settings.json。");
    }
    if (config.authToken() == null || config.authToken().isBlank()) {
      throw new IllegalStateException("未配置 API Key。请设置 AGENTCODE_AUTH_TOKEN，或写入 ~/.agentcode/settings.json。");
    }

    ObjectNode body = MAPPER.createObjectNode();
    body.put("model", config.model());
    body.put("max_tokens", config.maxOutputTokens());
    ArrayNode anthropicMessages = body.putArray("messages");
    ArrayNode toolDefs = body.putArray("tools");
    StringBuilder system = new StringBuilder();

    List<ToolDefinition> toolsToSend = visibleTools == null ? tools.list() : visibleTools;
    for (ToolDefinition tool : toolsToSend) {
      ObjectNode toolDef = toolDefs.addObject();
      toolDef.put("name", tool.name());
      toolDef.put("description", tool.description());
      toolDef.set("input_schema", tool.inputSchema());
    }

    for (int i = 0; i < messages.size(); i++) {
      ChatMessage message = messages.get(i);
      if (message instanceof ChatMessage.SystemMessage systemMessage) {
        if (!system.isEmpty()) system.append("\n\n");
        system.append(systemMessage.content());
      } else if (message instanceof ChatMessage.ToolResultMessage) {
        List<ChatMessage.ToolResultMessage> results = new ArrayList<>();
        while (i < messages.size() && messages.get(i) instanceof ChatMessage.ToolResultMessage result) {
          results.add(result);
          i++;
        }
        i--;
        appendToolResults(anthropicMessages, results);
      } else {
        appendMessage(anthropicMessages, message, config.stripThinking());
      }
    }
    if (!system.isEmpty()) {
      body.put("system", system.toString());
    }
    return body;
  }

  private HttpResponse<String> sendWithRetry(ObjectNode body) throws Exception {
    int attempts = Math.max(1, config.maxRetries() + 1);
    URI endpoint = endpointUri();
    for (int attempt = 1; attempt <= attempts; attempt++) {
      HttpRequest request = HttpRequest.newBuilder()
          .uri(endpoint)
          .timeout(modelTimeout())
          .header("content-type", "application/json")
          .header("anthropic-version", "2023-06-01")
          .header("x-api-key", config.authToken())
          .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
          .build();
      HttpResponse<String> response;
      try {
        response = client.send(request, HttpResponse.BodyHandlers.ofString());
      } catch (IOException e) {
        if (attempt == attempts) throw connectionFailure(endpoint, attempt, attempts, e);
        Thread.sleep(retryDelayMs(attempt, null));
        continue;
      }
      if (response.statusCode() < 400) {
        return response;
      }
      if (attempt == attempts || (response.statusCode() != 429 && response.statusCode() < 500)) {
        throw modelFailure(response.statusCode(), response.body());
      }
      Thread.sleep(retryDelayMs(attempt, response.headers().firstValue("retry-after").orElse(null)));
    }
    throw new IllegalStateException("Model request failed after retries");
  }

  private AgentStep sendStreaming(ObjectNode body, AgentLoopListener listener, ModelCallOptions options)
      throws Exception {
    int attempts = Math.max(1, config.maxRetries() + 1);
    URI endpoint = endpointUri();
    for (int attempt = 1; attempt <= attempts; attempt++) {
      HttpRequest request = HttpRequest.newBuilder()
          .uri(endpoint)
          .timeout(modelTimeout())
          .header("content-type", "application/json")
          .header("accept", "text/event-stream")
          .header("anthropic-version", "2023-06-01")
          .header("x-api-key", config.authToken())
          .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
          .build();
      HttpResponse<InputStream> response;
      try {
        response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
      } catch (IOException e) {
        if (attempt == attempts) throw connectionFailure(endpoint, attempt, attempts, e);
        Thread.sleep(retryDelayMs(attempt, null));
        continue;
      }
      if (response.statusCode() < 400) {
        return parseStreamingResponse(response.body(), listener);
      }
      String errorBody = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
      // 去掉被拒绝的可选字段后立即重发，不占普通重试次数。
      if (OptionalRequestFields.dropRejectedEffort(this, body, "output_config", options,
          response.statusCode(), errorBody, listener)) {
        attempt--;
        continue;
      }
      if (attempt == attempts || (response.statusCode() != 429 && response.statusCode() < 500)) {
        throw modelFailure(response.statusCode(), errorBody);
      }
      Thread.sleep(retryDelayMs(attempt, response.headers().firstValue("retry-after").orElse(null)));
    }
    throw new IllegalStateException("Model request failed after retries");
  }

  private IllegalStateException modelFailure(int status, String body) {
    if (rejectsImages(body)) {
      // 只映射本次失败。共享适配器的看图能力保持不变，避免 Web 并发会话互相关掉看图。
      return new IllegalStateException("看图失败，不是文件损坏。可关闭看图或更换模型。");
    }
    return new IllegalStateException("Model request failed: " + status + " " + body);
  }

  static boolean rejectsImages(String body) {
    if (body == null || body.isBlank()) return false;
    String lower = body.toLowerCase();
    // 只认明确的看图能力拒绝，避免把普通 invalid/cannot 误判成不能看图。
    return lower.contains("does not support image")
        || lower.contains("image input is not supported")
        || lower.contains("images are not supported")
        || lower.contains("image is not supported")
        || lower.contains("unsupported image input")
        || lower.contains("does not accept image");
  }

  private URI endpointUri() {
    return URI.create(config.baseUrl().replaceAll("/+$", "") + "/v1/messages");
  }

  private IllegalStateException connectionFailure(URI endpoint, int attempt, int attempts, IOException error) {
    String root = error.getMessage();
    Throwable cause = error.getCause();
    while (cause != null) {
      if (cause.getMessage() != null && !cause.getMessage().isBlank()) root += "; cause=" + cause.getMessage();
      cause = cause.getCause();
    }
    return new IllegalStateException("模型连接失败：POST " + endpoint + "；尝试 " + attempt + "/" + attempts
        + "；异常=" + error.getClass().getSimpleName() + "；原因=" + (root == null ? "未知网络错误" : root), error);
  }

  private Duration modelTimeout() {
    return Duration.ofSeconds(Math.max(30, config.modelTimeoutSeconds()));
  }

  private AgentStep parseStreamingResponse(InputStream stream, AgentLoopListener listener) throws Exception {
    List<ObjectNode> blocks = new ArrayList<>();
    List<StringBuilder> toolInputs = new ArrayList<>();
    ProviderUsage[] usage = new ProviderUsage[1];
    try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (!line.startsWith("data:")) continue;
        String data = line.substring("data:".length()).trim();
        if (data.isBlank() || "[DONE]".equals(data)) continue;
        JsonNode event = MAPPER.readTree(data);
        String type = event.path("type").asText();
        if ("content_block_start".equals(type)) {
          int index = event.path("index").asInt(blocks.size());
          ensureSize(blocks, index + 1);
          ensureSize(toolInputs, index + 1);
          JsonNode block = event.path("content_block");
          ObjectNode copy = block.isObject() ? block.deepCopy() : MAPPER.createObjectNode();
          if ("text".equals(copy.path("type").asText()) && !copy.has("text")) {
            copy.put("text", "");
          }
          if ("thinking".equals(copy.path("type").asText()) && !copy.has("thinking")) {
            copy.put("thinking", "");
          }
          if ("tool_use".equals(copy.path("type").asText())) {
            copy.set("input", MAPPER.createObjectNode());
            toolInputs.set(index, new StringBuilder());
          }
          blocks.set(index, copy);
        } else if ("content_block_delta".equals(type)) {
          int index = event.path("index").asInt(-1);
          if (index < 0) continue;
          ensureSize(blocks, index + 1);
          ensureSize(toolInputs, index + 1);
          ObjectNode block = blocks.get(index);
          if (block == null) {
            block = MAPPER.createObjectNode();
            blocks.set(index, block);
          }
          JsonNode delta = event.path("delta");
          String deltaType = delta.path("type").asText();
          if ("text_delta".equals(deltaType)) {
            String text = delta.path("text").asText("");
            block.put("type", "text");
            block.put("text", block.path("text").asText("") + text);
            if (!text.isEmpty()) listener.onAssistantDelta(text);
          } else if ("thinking_delta".equals(deltaType)) {
            String think = delta.path("thinking").asText("");
            block.put("type", "thinking");
            block.put("thinking", block.path("thinking").asText("") + think);
            if (!think.isEmpty()) listener.onThinkingDelta(think);
          } else if ("input_json_delta".equals(deltaType)) {
            String partial = delta.path("partial_json").asText("");
            StringBuilder input = toolInputs.get(index);
            if (input == null) {
              input = new StringBuilder();
              toolInputs.set(index, input);
            }
            input.append(partial);
          }
        } else if ("content_block_stop".equals(type)) {
          int index = event.path("index").asInt(-1);
          if (index >= 0 && index < blocks.size()) {
            ObjectNode block = blocks.get(index);
            if (block != null && "tool_use".equals(block.path("type").asText())) {
              String input = index < toolInputs.size() && toolInputs.get(index) != null
                  ? toolInputs.get(index).toString()
                  : "";
              if (!input.isBlank()) {
                try {
                  block.set("input", MAPPER.readTree(input));
                } catch (Exception ignored) {
                  block.set("input", MAPPER.createObjectNode());
                }
              }
            }
          }
        } else if ("message_delta".equals(type)) {
          usage[0] = mergeUsage(usage[0], parseUsage(event.path("usage")));
        } else if ("message_start".equals(type)) {
          usage[0] = mergeUsage(usage[0], parseUsage(event.path("message").path("usage")));
        } else if ("error".equals(type)) {
          throw new IllegalStateException("Model stream failed: " + event.path("error").toString());
        }
      }
    }

    ArrayNode content = MAPPER.createArrayNode();
    for (ObjectNode block : blocks) {
      if (block != null && !block.path("type").asText().isBlank()) {
        content.add(block);
      }
    }
    ObjectNode message = MAPPER.createObjectNode();
    message.set("content", content);
    if (usage[0] != null) {
      ObjectNode usageNode = message.putObject("usage");
      usageNode.put("input_tokens", usage[0].inputTokens());
      usageNode.put("output_tokens", usage[0].outputTokens());
      usageNode.put("cache_read_input_tokens", usage[0].cacheReadInputTokens());
      usageNode.put("cache_creation_input_tokens", usage[0].cacheCreationInputTokens());
    }
    return parseStep(message);
  }

  private static <T> void ensureSize(List<T> list, int size) {
    while (list.size() < size) list.add(null);
  }

  private static ProviderUsage mergeUsage(ProviderUsage previous, ProviderUsage next) {
    if (next == null) return previous;
    if (previous == null) return next;
    int input = Math.max(previous.inputTokens(), next.inputTokens());
    int output = Math.max(previous.outputTokens(), next.outputTokens());
    return new ProviderUsage(input, output, input + output, "anthropic",
        previous.cacheReadInputTokens() + next.cacheReadInputTokens(),
        previous.cacheCreationInputTokens() + next.cacheCreationInputTokens());
  }

  private static long retryDelayMs(int attempt, String retryAfter) {
    if (retryAfter != null) {
      try {
        return Math.max(0, Long.parseLong(retryAfter) * 1000L);
      } catch (NumberFormatException ignored) {
        // 继续走指数退避。
      }
    }
    return Math.min(8000L, 500L * (1L << Math.max(0, attempt - 1)));
  }

  private static void appendMessage(ArrayNode messages, ChatMessage message, boolean stripThinking) {
    ObjectNode next = messages.addObject();
    if (message instanceof ChatMessage.UserMessage user) {
      next.put("role", "user");
      next.put("content", user.content());
    } else if (message instanceof ChatMessage.AssistantMessage assistant) {
      next.put("role", "assistant");
      next.put("content", assistant.content());
    } else if (message instanceof ChatMessage.AssistantRawMessage raw) {
      next.put("role", "assistant");
      next.set("content", stripThinking ? stripThinkingBlocks(raw.content()) : raw.content());
    } else if (message instanceof ChatMessage.AssistantProgressMessage progress) {
      next.put("role", "assistant");
      next.put("content", "<progress>\n" + progress.content() + "\n</progress>");
    } else if (message instanceof ChatMessage.AssistantToolCallMessage call) {
      next.put("role", "assistant");
      ArrayNode content = next.putArray("content");
      ObjectNode block = content.addObject();
      block.put("type", "tool_use");
      block.put("id", call.toolUseId());
      block.put("name", call.toolName());
      block.set("input", call.input());
    } else if (message instanceof ChatMessage.ContextSummaryMessage summary) {
      next.put("role", "user");
      next.put("content", summary.content());
    }
  }

  private static JsonNode stripThinkingBlocks(JsonNode content) {
    if (content == null || !content.isArray()) return content;
    ArrayNode filtered = MAPPER.createArrayNode();
    for (JsonNode block : content) {
      if (!"thinking".equals(block.path("type").asText())) {
        filtered.add(block);
      }
    }
    return filtered;
  }

  private void appendToolResults(ArrayNode messages, List<ChatMessage.ToolResultMessage> results) {
    if (results.isEmpty()) return;
    ObjectNode next = messages.addObject();
    next.put("role", "user");
    ArrayNode content = next.putArray("content");
    for (ChatMessage.ToolResultMessage result : results) {
      ObjectNode block = content.addObject();
      block.put("type", "tool_result");
      block.put("tool_use_id", result.toolUseId());
      writeToolResultContent(block, result);
      block.put("is_error", result.isError());
    }
  }

  private void writeToolResultContent(ObjectNode block, ChatMessage.ToolResultMessage result) {
    List<MediaAttachment> images = result.attachments().stream()
        .filter(item -> item.bytes() != null && item.bytes().length > 0)
        .toList();
    if (images.isEmpty()) {
      block.put("content", result.content());
      return;
    }
    if (!supportsImages) {
      block.put("content", "当前模型不能看图");
      block.put("is_error", true);
      return;
    }
    ArrayNode parts = block.putArray("content");
    ObjectNode text = parts.addObject();
    text.put("type", "text");
    text.put("text", result.content() == null ? "" : result.content());
    for (MediaAttachment image : images) {
      ObjectNode imageBlock = parts.addObject();
      imageBlock.put("type", "image");
      ObjectNode source = imageBlock.putObject("source");
      source.put("type", "base64");
      source.put("media_type", image.mediaType());
      source.put("data", Base64.getEncoder().encodeToString(image.bytes()));
    }
  }

  private static AgentStep parseStep(JsonNode json) {
    ProviderUsage usage = parseUsage(json.get("usage"));
    List<ToolCall> calls = new ArrayList<>();
    StringBuilder text = new StringBuilder();
    for (JsonNode block : json.path("content")) {
      String type = block.path("type").asText();
      if ("text".equals(type)) {
        if (!text.isEmpty()) text.append("\n");
        text.append(block.path("text").asText());
      } else if ("tool_use".equals(type)) {
        calls.add(new ToolCall(
            block.path("id").asText(UUID.randomUUID().toString()),
            block.path("name").asText(),
            block.path("input")));
      }
    }
    String content = text.toString().trim();
    if (!calls.isEmpty()) {
      return new AgentStep.ToolCallsStep(
          calls,
          content,
          content.isBlank() ? null : AgentStep.ContentKind.PROGRESS,
          usage,
          json.path("content").deepCopy());
    }
    ParsedText parsed = parseAssistantText(content);
    return new AgentStep.AssistantStep(parsed.content(), parsed.kind(), usage);
  }

  private static ProviderUsage parseUsage(JsonNode usage) {
    if (usage == null || usage.isMissingNode()) return null;
    int cacheCreation = firstInt(usage, "cache_creation_input_tokens", "prompt_cache_miss_tokens", "cache_write_input_tokens");
    int cacheRead = firstInt(usage, "cache_read_input_tokens", "prompt_cache_hit_tokens", "cache_hit_tokens", "cached_tokens");
    int input = usage.path("input_tokens").asInt(0) + cacheCreation + cacheRead;
    int output = usage.path("output_tokens").asInt(0);
    int total = input + output;
    return total <= 0 ? null : new ProviderUsage(input, output, total, "anthropic", cacheRead, cacheCreation);
  }

  private static int firstInt(JsonNode node, String... names) {
    for (String name : names) if (node.has(name) && node.path(name).isNumber()) return node.path(name).asInt(0);
    return 0;
  }

  private static ParsedText parseAssistantText(String content) {
    String trimmed = content == null ? "" : content.trim();
    if (trimmed.startsWith("<progress>")) {
      return new ParsedText(trimmed.replaceFirst("(?is)^<progress>", "").replaceFirst("(?is)</progress>$", "").trim(),
          AgentStep.Kind.PROGRESS);
    }
    if (trimmed.startsWith("<final>")) {
      return new ParsedText(trimmed.replaceFirst("(?is)^<final>", "").replaceFirst("(?is)</final>$", "").trim(),
          AgentStep.Kind.FINAL);
    }
    return new ParsedText(trimmed, AgentStep.Kind.UNSPECIFIED);
  }

  private record ParsedText(String content, AgentStep.Kind kind) {
  }
}
