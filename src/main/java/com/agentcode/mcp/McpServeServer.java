package com.agentcode.mcp;

import com.agentcode.fs.PathRuleService;
import com.agentcode.fs.RejectingSecretReadPrompt;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.permissions.RejectingCommandApprovalPrompt;
import com.agentcode.permissions.SavedRuleOrDenyPrompt;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.tool.SavedAllowFileReviewPrompt;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.WorkspaceServices;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 对外 MCP stdio 服务器。只暴露只读工具；写文件和跑命令只认已保存允许规则。
 *
 * <p>不装配模型，不创建交互会话，也不注入 {@code ConsolePermissionPrompt}。
 */
public final class McpServeServer {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String DENY_NEXT =
      "到交互会话中修改，或先保存允许规则后再调用。";

  private final Path cwd;
  private final ToolRegistry tools;
  private final PermissionManager permissions;
  private final ModeController mode;
  private final ToolContext context;

  public McpServeServer(Path cwd) {
    this(cwd, new PermissionStore());
  }

  public McpServeServer(Path cwd, PermissionStore store) {
    this.cwd = cwd;
    this.mode = new ModeController();
    this.mode.switchIdle(AgentMode.ASK);
    WorkspaceServices services = WorkspaceServices.createDefault(cwd);
    this.tools = DefaultTools.createMcp(services);
    this.permissions = new PermissionManager(
        cwd,
        store == null ? new PermissionStore() : store,
        SavedRuleOrDenyPrompt.INSTANCE,
        mode,
        RejectingCommandApprovalPrompt.INSTANCE,
        new SessionNetworkGrants(),
        services.commandSandbox(),
        false,
        true);
    this.mode.bindPermissions(this.permissions);
    PathRuleService rules = PathRuleService.defaultFor(cwd);
    rules.reload(cwd);
    this.context = new ToolContext(cwd, permissions)
        .withModeController(mode)
        .withPathRuleService(rules)
        .withSecretReadPrompt(RejectingSecretReadPrompt.INSTANCE)
        .withFileReviewPrompt(SavedAllowFileReviewPrompt.INSTANCE)
        .withHeadless(true);
  }

  public void serve(InputStream in, OutputStream out) throws Exception {
    mode.beginTurn();
    try {
      while (true) {
        Frame frame = readFrame(in);
        if (frame == null) return;
        JsonNode request;
        try {
          request = MAPPER.readTree(frame.body());
        } catch (Exception error) {
          writeFrame(out, errorResponse(null, -32700, "无法解析 MCP 帧"), frame.newline());
          continue;
        }
        if (request == null || !request.has("method")) {
          writeFrame(out, errorResponse(request == null ? null : request.get("id"), -32600, "无效请求"),
              frame.newline());
          continue;
        }
        String method = request.path("method").asText("");
        JsonNode id = request.get("id");
        if (id == null || id.isNull()) {
          continue;
        }
        ObjectNode response = handle(method, request.path("params"), id);
        writeFrame(out, MAPPER.writeValueAsString(response), frame.newline());
      }
    } finally {
      mode.endTurn();
    }
  }

  ObjectNode handle(String method, JsonNode params, JsonNode id) {
    return switch (method) {
      case "initialize" -> result(id, initializeResult());
      case "ping" -> result(id, MAPPER.createObjectNode());
      case "tools/list" -> result(id, listTools());
      case "tools/call" -> result(id, callTool(params));
      default -> errorObject(id, -32601, "未知方法：" + method);
    };
  }

  private ObjectNode initializeResult() {
    ObjectNode result = MAPPER.createObjectNode();
    result.put("protocolVersion", "2024-11-05");
    result.set("capabilities", MAPPER.createObjectNode().set("tools", MAPPER.createObjectNode()));
    result.set("serverInfo", MAPPER.createObjectNode().put("name", "agentcode").put("version", "0.1.0"));
    return result;
  }

  private ObjectNode listTools() {
    ObjectNode result = MAPPER.createObjectNode();
    ArrayNode items = result.putArray("tools");
    for (ToolDefinition tool : tools.list()) {
      if (McpServeExposure.of(tool.name()) != McpServeExposure.LISTED_READ) continue;
      ObjectNode item = items.addObject();
      item.put("name", tool.name());
      item.put("description", tool.description());
      item.set("inputSchema", tool.inputSchema());
    }
    return result;
  }

  private ObjectNode callTool(JsonNode params) {
    String name = params.path("name").asText("");
    JsonNode arguments = params.path("arguments");
    if (arguments == null || arguments.isMissingNode() || arguments.isNull()) {
      arguments = MAPPER.createObjectNode();
    }
    ToolResult executed = executeExposed(name, arguments);
    ObjectNode result = MAPPER.createObjectNode();
    ArrayNode content = result.putArray("content");
    content.addObject().put("type", "text").put("text", executed.output() == null ? "" : executed.output());
    result.put("isError", !executed.ok());
    return result;
  }

  private ToolResult executeExposed(String name, JsonNode arguments) {
    McpServeExposure exposure = McpServeExposure.of(name);
    if (exposure == McpServeExposure.ALWAYS_DENY) {
      return ToolResult.error("对外 MCP 拒绝调用 " + name + "。请到交互会话完成。");
    }
    if (exposure == McpServeExposure.SAVED_PERMISSION && "run_command".equals(name)) {
      CommandParts parts = commandParts(arguments);
      if (!permissions.hasSavedCommandAllow(parts.executable(), parts.args())) {
        return ToolResult.error("没有已保存的命令允许规则，已拒绝执行。" + DENY_NEXT);
      }
    }
    if (exposure == McpServeExposure.SAVED_PERMISSION && !"run_command".equals(name)) {
      ToolResult written = tools.execute(name, arguments, context);
      if (!written.ok() && (written.output() == null || written.output().isBlank()
          || written.output().contains("not allowed") || written.output().contains("Write path"))) {
        return ToolResult.error((written.output() == null ? "写文件被拒绝。" : written.output())
            + " " + DENY_NEXT);
      }
      return written;
    }
    return tools.execute(name, arguments, context);
  }

  private static CommandParts commandParts(JsonNode arguments) {
    String command = arguments.path("command").asText("").trim();
    List<String> args = new ArrayList<>();
    if (arguments.has("args") && arguments.path("args").isArray() && arguments.path("args").size() > 0) {
      for (JsonNode arg : arguments.path("args")) args.add(arg.asText());
      return new CommandParts(command, args);
    }
    List<String> split = splitCommand(command);
    if (split.isEmpty()) return new CommandParts(command, List.of());
    return new CommandParts(split.getFirst(), split.subList(1, split.size()));
  }

  private static List<String> splitCommand(String command) {
    if (command == null || command.isBlank()) return List.of();
    return List.of(command.trim().split("\\s+"));
  }

  private static ObjectNode result(JsonNode id, JsonNode result) {
    ObjectNode response = MAPPER.createObjectNode();
    response.put("jsonrpc", "2.0");
    if (id != null) response.set("id", id);
    response.set("result", result);
    return response;
  }

  private static String errorResponse(JsonNode id, int code, String message) throws Exception {
    return MAPPER.writeValueAsString(errorObject(id, code, message));
  }

  private static ObjectNode errorObject(JsonNode id, int code, String message) {
    ObjectNode response = MAPPER.createObjectNode();
    response.put("jsonrpc", "2.0");
    if (id != null) response.set("id", id);
    else response.putNull("id");
    ObjectNode error = response.putObject("error");
    error.put("code", code);
    error.put("message", message);
    return response;
  }

  private static Frame readFrame(InputStream in) throws Exception {
    ByteArrayOutputStream first = new ByteArrayOutputStream();
    int value;
    while ((value = in.read()) != -1) {
      if (value == '\n') break;
      if (value != '\r') first.write(value);
    }
    if (value == -1 && first.size() == 0) return null;
    String line = first.toString(StandardCharsets.UTF_8);
    if (line.isBlank()) return readFrame(in);
    if (line.trim().startsWith("{")) {
      return new Frame(line, true);
    }
    int contentLength = -1;
    if (line.toLowerCase().startsWith("content-length:")) {
      contentLength = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
    }
    while (true) {
      String header = readLine(in);
      if (header == null) return null;
      if (header.isEmpty()) break;
      int colon = header.indexOf(':');
      if (colon > 0 && "content-length".equalsIgnoreCase(header.substring(0, colon).trim())) {
        contentLength = Integer.parseInt(header.substring(colon + 1).trim());
      }
    }
    if (contentLength < 0) {
      throw new IllegalStateException("MCP 帧缺少 Content-Length");
    }
    byte[] body = in.readNBytes(contentLength);
    return new Frame(new String(body, StandardCharsets.UTF_8), false);
  }

  private static String readLine(InputStream in) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    int value;
    while ((value = in.read()) != -1) {
      if (value == '\n') return out.toString(StandardCharsets.UTF_8);
      if (value != '\r') out.write(value);
    }
    return out.size() == 0 ? null : out.toString(StandardCharsets.UTF_8);
  }

  private static void writeFrame(OutputStream out, String json, boolean newline) throws Exception {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    if (newline) {
      out.write(body);
      out.write('\n');
    } else {
      out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
      out.write(body);
    }
    out.flush();
  }

  private record Frame(String body, boolean newline) {
  }

  private record CommandParts(String executable, List<String> args) {
  }
}
