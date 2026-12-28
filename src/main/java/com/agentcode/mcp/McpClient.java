package com.agentcode.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** stdio MCP 客户端。读取受超时约束，超时或进程退出后失败关闭。 */
public class McpClient implements AutoCloseable {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
  private final McpServerConfig config;
  private final Duration requestTimeout;
  private Process process;
  private InputStream reader;
  private OutputStream writer;
  private int nextId = 1;

  public McpClient(McpServerConfig config) {
    this(config, DEFAULT_TIMEOUT);
  }

  public McpClient(McpServerConfig config, Duration requestTimeout) {
    this.config = config;
    this.requestTimeout = requestTimeout == null ? DEFAULT_TIMEOUT : requestTimeout;
  }

  McpClient(McpServerConfig config, InputStream reader, OutputStream writer) {
    this.config = config;
    this.requestTimeout = DEFAULT_TIMEOUT;
    this.reader = reader;
    this.writer = writer;
  }

  public List<McpToolSummary> listTools() throws Exception {
    start();
    initialize();
    JsonNode result = request("tools/list", MAPPER.createObjectNode());
    List<McpToolSummary> tools = new ArrayList<>();
    for (JsonNode tool : result.path("tools")) {
      tools.add(new McpToolSummary(
          config.name(),
          tool.path("name").asText(),
          tool.path("description").asText(""),
          tool.path("inputSchema"),
          tool.path("annotations").path("readOnlyHint").asBoolean(false)));
    }
    return tools;
  }

  public JsonNode callTool(String toolName, JsonNode arguments) throws Exception {
    start();
    initialize();
    ObjectNode params = MAPPER.createObjectNode();
    params.put("name", toolName);
    params.set("arguments", arguments == null ? MAPPER.createObjectNode() : arguments);
    return request("tools/call", params);
  }

  public JsonNode listResources() throws Exception {
    start();
    initialize();
    return request("resources/list", MAPPER.createObjectNode());
  }

  public JsonNode readResource(String uri) throws Exception {
    start();
    initialize();
    ObjectNode params = MAPPER.createObjectNode();
    params.put("uri", uri);
    return request("resources/read", params);
  }

  public JsonNode listPrompts() throws Exception {
    start();
    initialize();
    return request("prompts/list", MAPPER.createObjectNode());
  }

  public JsonNode getPrompt(String name, JsonNode arguments) throws Exception {
    start();
    initialize();
    ObjectNode params = MAPPER.createObjectNode();
    params.put("name", name);
    if (arguments != null && !arguments.isMissingNode() && !arguments.isNull()) {
      params.set("arguments", arguments);
    }
    return request("prompts/get", params);
  }

  private void initialize() throws Exception {
    ObjectNode initParams = MAPPER.createObjectNode();
    initParams.put("protocolVersion", "2024-11-05");
    initParams.set("capabilities", MAPPER.createObjectNode());
    initParams.set("clientInfo", MAPPER.createObjectNode().put("name", "agentcode").put("version", "0.1.0"));
    request("initialize", initParams);
    ObjectNode notification = MAPPER.createObjectNode();
    notification.put("jsonrpc", "2.0");
    notification.put("method", "notifications/initialized");
    writeFrame(MAPPER.writeValueAsString(notification));
  }

  private static final boolean IS_WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

  private void start() throws Exception {
    if (process != null && process.isAlive()) return;
    List<String> command = new ArrayList<>();
    command.add(config.command());
    command.addAll(config.args());
    if (IS_WINDOWS) command = resolveWindowsCommand(command);
    ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
    if (config.workingDirectory() != null) {
      builder.directory(config.workingDirectory().toFile());
    }
    builder.environment().putAll(config.env());
    process = builder.start();
    reader = new BufferedInputStream(process.getInputStream());
    writer = process.getOutputStream();
  }

  /** 在 Windows 上，如果命令是 .cmd/.bat 包装器，直接找到并使用真实可执行文件。 */
  private List<String> resolveWindowsCommand(List<String> original) {
    String cmd = original.get(0);
    String lower = cmd.toLowerCase();
    if (lower.endsWith(".exe") || lower.endsWith(".com")) return original;
    // 解析为完整路径
    String resolved = null;
    if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
      resolved = findInPath(cmd);
    } else {
      for (String ext : new String[]{".exe", ".cmd", ".bat"}) {
        resolved = findInPath(cmd + ext);
        if (resolved != null) break;
      }
    }
    if (resolved == null) return original;
    if (!resolved.toLowerCase().endsWith(".cmd") && !resolved.toLowerCase().endsWith(".bat")) {
      // 找到 .exe，直接使用
      List<String> result = new ArrayList<>();
      result.add(resolved);
      result.addAll(original.subList(1, original.size()));
      return result;
    }
    // 这是 .cmd/.bat，在旁边查找真实可执行文件
    List<String> unwrapped = unwrapCmd(resolved);
    if (unwrapped != null) {
      unwrapped.addAll(original.subList(1, original.size()));
      return unwrapped;
    }
    return original;
  }

  /** 根据 .cmd/.bat 路径，在同一目录树中查找 node.exe 和 JS 入口。 */
  private List<String> unwrapCmd(String cmdPath) {
    Path dir = Path.of(cmdPath).getParent();
    // 在同一目录查找 node.exe
    Path nodeExe = dir.resolve("node.exe");
    if (!Files.exists(nodeExe)) return null;
    // 查找常见的 npm 包装 JS 入口
    String[] candidates = {
        "node_modules/npm/bin/npx-cli.js",
        "node_modules/npm/bin/npm-cli.js",
        "node_modules/npm/bin/npm-prefix.js"
    };
    for (String js : candidates) {
      Path jsPath = dir.resolve(js);
      if (Files.exists(jsPath)) {
        List<String> result = new ArrayList<>();
        result.add(nodeExe.toString());
        result.add(jsPath.toString());
        return result;
      }
    }
    return null;
  }

  private static String findInPath(String name) {
    String pathEnv = System.getenv("PATH");
    if (pathEnv == null) return null;
    for (String dir : pathEnv.split(File.pathSeparator)) {
      Path candidate = Path.of(dir.trim(), name);
      if (Files.exists(candidate)) return candidate.toString();
    }
    return null;
  }

  JsonNode request(String method, JsonNode params) throws Exception {
    int id = nextId++;
    ObjectNode body = MAPPER.createObjectNode();
    body.put("jsonrpc", "2.0");
    body.put("id", id);
    body.put("method", method);
    body.set("params", params);
    writeFrame(MAPPER.writeValueAsString(body));

    long deadline = System.nanoTime() + requestTimeout.toNanos();
    while (System.nanoTime() < deadline) {
      JsonNode response;
      try {
        response = MAPPER.readTree(readFrame(deadline));
      } catch (JsonProcessingException ignored) {
        continue; // 跳过无法解析的噪声行，超时和进程退出仍向上抛
      }
      if (response.path("id").asInt(-1) != id) continue;
      if (response.has("error")) {
        throw new IllegalStateException(response.get("error").toString());
      }
      return response.path("result");
    }
    abortProcess();
    throw timedOut();
  }

  void writeFrame(String json) throws Exception {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    if ("newline-json".equals(config.protocol())) {
      writer.write(body);
      writer.write('\n');
    } else {
      writer.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
      writer.write(body);
    }
    writer.flush();
  }

  String readFrame() throws Exception {
    return readFrame(System.nanoTime() + requestTimeout.toNanos());
  }

  private String readFrame(long deadline) throws Exception {
    if ("newline-json".equals(config.protocol())) {
      while (true) {
        String line = readLine(deadline);
        if (line.isBlank()) continue;
        if (!line.trim().startsWith("{")) continue; // skip stderr noise
        return line;
      }
    }

    int contentLength = -1;
    while (true) {
      String header = readLine(deadline);
      if (header.isEmpty()) break;
      int colon = header.indexOf(':');
      if (colon > 0 && "content-length".equalsIgnoreCase(header.substring(0, colon).trim())) {
        contentLength = Integer.parseInt(header.substring(colon + 1).trim());
      }
    }
    if (contentLength < 0) {
      throw new IllegalStateException("MCP content-length response missing Content-Length header");
    }
    byte[] body = readNBytes(contentLength, deadline);
    if (body.length != contentLength) {
      throw new IllegalStateException("MCP response ended before full Content-Length body was read");
    }
    return new String(body, StandardCharsets.UTF_8);
  }

  private String readLine(long deadline) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    while (true) {
      int value = readByte(deadline);
      if (value == '\n') break;
      if (value != '\r') out.write(value);
    }
    return out.toString(StandardCharsets.UTF_8);
  }

  private byte[] readNBytes(int length, long deadline) throws Exception {
    byte[] body = new byte[length];
    int offset = 0;
    while (offset < length) {
      body[offset++] = (byte) readByte(deadline);
    }
    return body;
  }

  /** 按截止时间读取一个字节。进程退出或超时都立即失败，避免堵在阻塞 read 上。 */
  private int readByte(long deadline) throws Exception {
    while (true) {
      if (System.nanoTime() >= deadline) {
        abortProcess();
        throw timedOut();
      }
      if (reader.available() > 0 || process == null || !process.isAlive()) {
        int value = reader.read();
        if (value >= 0) return value;
        throw new IllegalStateException("MCP server " + config.name() + " closed stdout before responding");
      }
      Thread.sleep(15);
    }
  }

  private IllegalStateException timedOut() {
    return new IllegalStateException("Timed out waiting for MCP response from " + config.name());
  }

  private void abortProcess() {
    if (process == null || !process.isAlive()) return;
    process.destroyForcibly();
  }

  @Override
  public void close() throws Exception {
    if (process == null) return;
    process.destroy();
    process.waitFor(2, TimeUnit.SECONDS);
    if (process.isAlive()) process.destroyForcibly();
  }
}
