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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI Chat Completions 兼容适配器。
 *
 * <p>默认不能看图。用户打开 {@code openaiSupportsImages} 后才把图片写入请求。
 * 用量缺失时 {@link ProviderUsage#source()} 为 {@code unknown}，不编造数字。
 */
public class OpenAiModelAdapter implements ModelAdapter {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  static final String CANNOT_SEE_IMAGES = "当前模型不能看图";
  static final String IMAGE_REJECTED = "看图失败，不是文件损坏。可关闭看图或更换模型。";

  private final RuntimeConfig config;
  private final ToolRegistry tools;
  private final HttpClient client;
  private volatile boolean usageOptionRejected;

  public OpenAiModelAdapter(RuntimeConfig config, ToolRegistry tools) {
    this.config = config;
    this.tools = tools;
    this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
  }

  @Override
  public boolean supportsImages() {
    return config.openaiSupportsImages();
  }

  /** 按当前消息构造请求体，不发网络。 */
  public ObjectNode requestBody(List<ChatMessage> messages) {
    return buildRequestBody(messages, tools.list());
  }

  @Override
  public AgentStep next(List<ChatMessage> messages) throws Exception {
    ObjectNode body = buildRequestBody(messages, tools.list());
    HttpResponse<String> response = sendWithRetry(body, false);
    return parseStep(MAPPER.readTree(response.body()));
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
    if (!usageOptionRejected) body.putObject("stream_options").put("include_usage", true);
    if (OptionalRequestFields.shouldSendEffort(this, resolved)) {
      body.put("reasoning_effort", resolved.effort().protocolValue());
    }
    return sendStreaming(body, listener == null ? AgentLoopListener.NOOP : listener, resolved);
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
    ArrayNode openaiMessages = body.putArray("messages");
    ArrayNode toolDefs = body.putArray("tools");
    List<ToolDefinition> toolsToSend = visibleTools == null ? tools.list() : visibleTools;
    for (ToolDefinition tool : toolsToSend) {
      ObjectNode toolDef = toolDefs.addObject();
      toolDef.put("type", "function");
      ObjectNode function = toolDef.putObject("function");
      function.put("name", tool.name());
      function.put("description", tool.description());
      function.set("parameters", tool.inputSchema());
    }
    for (ChatMessage message : messages) {
      appendMessage(openaiMessages, message);
    }
    return body;
  }

  private void appendMessage(ArrayNode messages, ChatMessage message) {
    if (message instanceof ChatMessage.SystemMessage system) {
      messages.addObject().put("role", "system").put("content", system.content());
    } else if (message instanceof ChatMessage.UserMessage user) {
      messages.addObject().put("role", "user").put("content", user.content());
    } else if (message instanceof ChatMessage.AssistantMessage assistant) {
      messages.addObject().put("role", "assistant").put("content", assistant.content());
    } else if (message instanceof ChatMessage.AssistantProgressMessage progress) {
      messages.addObject().put("role", "assistant").put("content", progress.content());
    } else if (message instanceof ChatMessage.AssistantRawMessage raw) {
      messages.addObject().put("role", "assistant").put("content", raw.content() == null ? "" : raw.content().toString());
    } else if (message instanceof ChatMessage.AssistantToolCallMessage call) {
      ObjectNode next = messages.addObject();
      next.put("role", "assistant");
      next.putNull("content");
      ArrayNode toolCalls = next.putArray("tool_calls");
      ObjectNode toolCall = toolCalls.addObject();
      toolCall.put("id", call.toolUseId());
      toolCall.put("type", "function");
      ObjectNode function = toolCall.putObject("function");
      function.put("name", call.toolName());
      function.put("arguments", call.input() == null ? "{}" : call.input().toString());
    } else if (message instanceof ChatMessage.ToolResultMessage result) {
      ObjectNode next = messages.addObject();
      next.put("role", "tool");
      next.put("tool_call_id", result.toolUseId());
      next.put("content", toolResultContent(result));
      appendImagesIfSupported(messages, result);
    } else if (message instanceof ChatMessage.ContextSummaryMessage summary) {
      messages.addObject().put("role", "system").put("content", summary.content());
    }
  }

  private String toolResultContent(ChatMessage.ToolResultMessage result) {
    boolean hasImages = result.attachments().stream()
        .anyMatch(item -> item.bytes() != null && item.bytes().length > 0);
    if (hasImages && !supportsImages()) return CANNOT_SEE_IMAGES;
    return result.content() == null ? "" : result.content();
  }

  private void appendImagesIfSupported(ArrayNode messages, ChatMessage.ToolResultMessage result) {
    if (!supportsImages()) return;
    List<MediaAttachment> images = result.attachments().stream()
        .filter(item -> item.bytes() != null && item.bytes().length > 0)
        .toList();
    if (images.isEmpty()) return;
    ObjectNode next = messages.addObject();
    next.put("role", "user");
    ArrayNode content = next.putArray("content");
    content.addObject().put("type", "text").put("text", "图片附件");
    for (MediaAttachment image : images) {
      ObjectNode imageNode = content.addObject();
      imageNode.put("type", "image_url");
      imageNode.putObject("image_url").put("url",
          "data:" + image.mediaType() + ";base64," + Base64.getEncoder().encodeToString(image.bytes()));
    }
  }

  private HttpResponse<String> sendWithRetry(ObjectNode body, boolean stream) throws Exception {
    int attempts = Math.max(1, config.maxRetries() + 1);
    URI endpoint = endpointUri();
    for (int attempt = 1; attempt <= attempts; attempt++) {
      HttpRequest request = requestBuilder(endpoint, body, stream).build();
      HttpResponse<String> response;
      try {
        response = client.send(request, HttpResponse.BodyHandlers.ofString());
      } catch (IOException error) {
        if (attempt == attempts) throw connectionFailure(endpoint, attempt, attempts, error);
        Thread.sleep(retryDelayMs(attempt));
        continue;
      }
      if (response.statusCode() < 400) return response;
      if (attempt == attempts || (response.statusCode() != 429 && response.statusCode() < 500)) {
        throw modelFailure(response.statusCode(), response.body());
      }
      Thread.sleep(retryDelayMs(attempt));
    }
    throw new IllegalStateException("Model request failed after retries");
  }

  private AgentStep sendStreaming(ObjectNode body, AgentLoopListener listener, ModelCallOptions options)
      throws Exception {
    int attempts = Math.max(1, config.maxRetries() + 1);
    URI endpoint = endpointUri();
    for (int attempt = 1; attempt <= attempts; attempt++) {
      HttpRequest request = requestBuilder(endpoint, body, true).build();
      HttpResponse<InputStream> response;
      try {
        response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
      } catch (IOException error) {
        if (attempt == attempts) throw connectionFailure(endpoint, attempt, attempts, error);
        Thread.sleep(retryDelayMs(attempt));
        continue;
      }
      if (response.statusCode() < 400) {
        return parseStreamingResponse(response.body(), listener);
      }
      String errorBody = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
      // 去掉被拒绝的可选字段后立即重发，不占普通重试次数。
      if (OptionalRequestFields.dropRejectedEffort(this, body, "reasoning_effort", options,
          response.statusCode(), errorBody, listener)) {
        attempt--;
        continue;
      }
      if (body.has("stream_options") && OptionalRequestFields.rejects(response.statusCode(), errorBody,
          "stream_options", "include_usage")) {
        usageOptionRejected = true;
        body.remove("stream_options");
        attempt--;
        continue;
      }
      if (attempt == attempts || (response.statusCode() != 429 && response.statusCode() < 500)) {
        throw modelFailure(response.statusCode(), errorBody);
      }
      Thread.sleep(retryDelayMs(attempt));
    }
    throw new IllegalStateException("Model request failed after retries");
  }

  private HttpRequest.Builder requestBuilder(URI endpoint, ObjectNode body, boolean stream) throws Exception {
    HttpRequest.Builder builder = HttpRequest.newBuilder()
        .uri(endpoint)
        .timeout(Duration.ofSeconds(Math.max(30, config.modelTimeoutSeconds())))
        .header("content-type", "application/json")
        .header("Authorization", "Bearer " + config.authToken())
        .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)));
    if (stream) builder.header("accept", "text/event-stream");
    return builder;
  }

  private AgentStep parseStreamingResponse(InputStream stream, AgentLoopListener listener) throws Exception {
    StringBuilder text = new StringBuilder();
    Map<Integer, ToolCallBuffer> toolCalls = new LinkedHashMap<>();
    ProviderUsage usage = null;
    try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (!line.startsWith("data:")) continue;
        String data = line.substring("data:".length()).trim();
        if (data.isBlank() || "[DONE]".equals(data)) continue;
        JsonNode event = MAPPER.readTree(data);
        if (event.has("usage") && (usage == null || event.hasNonNull("usage"))) usage = parseUsage(event.get("usage"));
        JsonNode choice = event.path("choices").path(0);
        JsonNode delta = choice.path("delta");
        String content = delta.path("content").asText("");
        if (!content.isEmpty()) {
          text.append(content);
          listener.onAssistantDelta(content);
        }
        for (JsonNode call : delta.path("tool_calls")) {
          int index = call.path("index").asInt(toolCalls.size());
          ToolCallBuffer buffer = toolCalls.computeIfAbsent(index, ignored -> new ToolCallBuffer());
          if (call.hasNonNull("id")) buffer.id = call.path("id").asText();
          JsonNode function = call.path("function");
          if (function.hasNonNull("name")) buffer.name = function.path("name").asText();
          if (function.has("arguments")) buffer.arguments.append(function.path("arguments").asText(""));
        }
        JsonNode message = choice.path("message");
        if (message.has("content") && text.isEmpty()) {
          text.append(message.path("content").asText(""));
        }
      }
    }
    return toStep(text.toString(), toolCalls, usage);
  }

  private static AgentStep parseStep(JsonNode json) {
    ProviderUsage usage = parseUsage(json.get("usage"));
    JsonNode message = json.path("choices").path(0).path("message");
    String text = message.path("content").asText("");
    Map<Integer, ToolCallBuffer> toolCalls = new LinkedHashMap<>();
    int index = 0;
    for (JsonNode call : message.path("tool_calls")) {
      ToolCallBuffer buffer = new ToolCallBuffer();
      buffer.id = call.path("id").asText("call_" + index);
      buffer.name = call.path("function").path("name").asText();
      buffer.arguments.append(call.path("function").path("arguments").asText("{}"));
      toolCalls.put(index++, buffer);
    }
    return toStep(text, toolCalls, usage);
  }

  private static AgentStep toStep(String text, Map<Integer, ToolCallBuffer> toolCalls, ProviderUsage usage) {
    if (!toolCalls.isEmpty()) {
      List<ToolCall> calls = new ArrayList<>();
      for (ToolCallBuffer buffer : toolCalls.values()) {
        JsonNode input;
        try {
          input = MAPPER.readTree(buffer.arguments.isEmpty() ? "{}" : buffer.arguments.toString());
        } catch (Exception ignored) {
          input = MAPPER.createObjectNode();
        }
        calls.add(new ToolCall(buffer.id == null ? "call" : buffer.id, buffer.name, input));
      }
      return new AgentStep.ToolCallsStep(calls, text, AgentStep.ContentKind.PROGRESS, usage);
    }
    return new AgentStep.AssistantStep(text, AgentStep.Kind.FINAL, usage);
  }

  static ProviderUsage parseUsage(JsonNode usage) {
    if (usage == null || usage.isMissingNode() || usage.isNull() || !usage.isObject()) {
      return new ProviderUsage(0, 0, 0, "unknown");
    }
    boolean hasPrompt = usage.has("prompt_tokens");
    boolean hasCompletion = usage.has("completion_tokens");
    boolean hasTotal = usage.has("total_tokens");
    if (!hasPrompt && !hasCompletion && !hasTotal) {
      return new ProviderUsage(0, 0, 0, "unknown");
    }
    int input = usage.path("prompt_tokens").asInt(0);
    int output = usage.path("completion_tokens").asInt(0);
    int total = hasTotal ? usage.path("total_tokens").asInt(input + output) : input + output;
    // OpenAI 的输入量已包含缓存命中部分。
    int cached = usage.path("prompt_tokens_details").path("cached_tokens").asInt(
        usage.path("prompt_cache_hit_tokens").asInt(usage.path("cached_tokens").asInt(0)));
    return new ProviderUsage(input, output, total, "openai", cached, 0);
  }

  private URI endpointUri() {
    return URI.create(config.baseUrl().replaceAll("/+$", "") + "/v1/chat/completions");
  }

  private IllegalStateException modelFailure(int status, String body) {
    if (supportsImages() && rejectsImages(body)) {
      return new IllegalStateException(IMAGE_REJECTED);
    }
    if (!supportsImages() && rejectsImages(body)) {
      return new IllegalStateException(CANNOT_SEE_IMAGES);
    }
    return new IllegalStateException("模型请求失败：HTTP " + status + " " + body);
  }

  static boolean rejectsImages(String body) {
    if (body == null || body.isBlank()) return false;
    String lower = body.toLowerCase();
    return lower.contains("does not support image")
        || lower.contains("image input is not supported")
        || lower.contains("images are not supported")
        || lower.contains("image is not supported")
        || lower.contains("unsupported image")
        || lower.contains("does not accept image");
  }

  private IllegalStateException connectionFailure(URI endpoint, int attempt, int attempts, IOException error) {
    String root = error.getMessage();
    return new IllegalStateException("模型连接失败：POST " + endpoint + "；尝试 " + attempt + "/" + attempts
        + "；原因=" + (root == null ? "未知网络错误" : root), error);
  }

  private static long retryDelayMs(int attempt) {
    return Math.min(8000L, 500L * (1L << Math.max(0, attempt - 1)));
  }

  private static final class ToolCallBuffer {
    String id;
    String name;
    final StringBuilder arguments = new StringBuilder();
  }
}
