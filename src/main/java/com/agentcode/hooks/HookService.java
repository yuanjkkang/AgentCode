package com.agentcode.hooks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.sandbox.CommandSandbox;
import com.agentcode.sandbox.SandboxRequest;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 读取并运行当前执行工作区的项目钩子。
 *
 * <p>没有配置文件时保持第三期行为。文件损坏时本轮失败关闭。
 * 钩子不弹审批；{@code curl}、{@code wget} 和解释器 {@code -c} 直接拒绝。
 * 计划和只读模式下由调用方关闭工作区写入。
 */
public final class HookService {
  static final int MAX_OUTPUT_CHARS = 4_000;
  static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final CommandSandbox sandbox;
  private final Duration timeout;
  private Path workspace;
  private List<HookSpec> pre = List.of();
  private List<HookSpec> post = List.of();
  private List<HookSpec> stop = List.of();
  private String loadError;
  private boolean allowWorkspaceWrite = true;
  private int stopInvocations;

  public HookService() {
    this(CommandSandbox.systemDefault(), DEFAULT_TIMEOUT);
  }

  public HookService(CommandSandbox sandbox, Duration timeout) {
    this.sandbox = sandbox == null ? CommandSandbox.systemDefault() : sandbox;
    this.timeout = timeout == null || timeout.isZero() || timeout.isNegative() ? DEFAULT_TIMEOUT : timeout;
  }

  /** 按执行工作区重新加载。没有文件时清空钩子；损坏时记下错误，由循环失败关闭。 */
  public void load(Path executionCwd) {
    this.workspace = executionCwd;
    this.pre = List.of();
    this.post = List.of();
    this.stop = List.of();
    this.loadError = null;
    if (executionCwd == null) {
      loadError = "hooks.json 无法解析：缺少执行工作区";
      return;
    }
    Path file = executionCwd.resolve(".agentcode").resolve("hooks.json");
    if (!Files.exists(file)) return;
    if (!Files.isRegularFile(file)) {
      loadError = "hooks.json 无法解析：不是普通文件";
      return;
    }
    Path resolved = CanonicalPath.resolve(file);
    Path root = CanonicalPath.resolve(executionCwd);
    if (!resolved.startsWith(root)) {
      loadError = "hooks.json 无法解析：必须位于当前执行工作区内";
      return;
    }
    try {
      JsonNode json = MAPPER.readTree(Files.readString(resolved));
      JsonNode hooks = json.path("hooks");
      if (!hooks.isObject()) {
        loadError = "hooks.json 无法解析：缺少 hooks 对象";
        return;
      }
      var fields = hooks.fieldNames();
      while (fields.hasNext()) {
        String name = fields.next();
        if (HookEvent.fromWire(name) == null) {
          loadError = "hooks.json 无法解析：无法识别的时机 " + name;
          return;
        }
      }
      this.pre = parseList(hooks.get("PreToolUse"));
      this.post = parseList(hooks.get("PostToolUse"));
      this.stop = parseList(hooks.get("Stop"));
    } catch (Exception error) {
      loadError = "hooks.json 无法解析：" + (error.getMessage() == null ? error.toString() : error.getMessage());
    }
  }

  public boolean loadFailed() {
    return loadError != null && !loadError.isBlank();
  }

  public String loadError() {
    return loadError == null ? "" : loadError;
  }

  /** 计划或只读模式下关闭工作区写入，避免钩子绕过模式限制改文件。 */
  public void setAllowWorkspaceWrite(boolean allowWorkspaceWrite) {
    this.allowWorkspaceWrite = allowWorkspaceWrite;
  }

  /** 该工具是否配置了前置或后置钩子。钩子可能有副作用，这类调用不并行。 */
  public boolean hasToolHooks(String toolName) {
    return !matching(pre, toolName).isEmpty() || !matching(post, toolName).isEmpty();
  }

  public boolean hasAnyToolHooks() {
    return !pre.isEmpty() || !post.isEmpty();
  }

  public HookDecision preToolUse(String toolName, JsonNode toolInput, Path cwd) {
    for (HookSpec spec : matching(pre, toolName)) {
      RunResult result = run(HookEvent.PRE_TOOL_USE, spec, toolName, toolInput, cwd);
      if (result.exitCode() == 0) continue;
      String reason = result.output().isBlank()
          ? "PreToolUse 失败，退出码 " + result.exitCode()
          : result.output();
      return HookDecision.deny(reason);
    }
    return HookDecision.allow("");
  }

  /** 后置钩子失败只返回记录，不改写已经产生的工具结果。 */
  public String postToolUse(String toolName, JsonNode toolInput, Path cwd) {
    return runAll(HookEvent.POST_TOOL_USE, matching(post, toolName), toolName, toolInput, cwd);
  }

  public String stop(Path cwd) {
    stopInvocations++;
    return runAll(HookEvent.STOP, stop, "", null, cwd);
  }

  /** 本服务实例上 Stop 被调用的次数。子循环结束时不得增加。 */
  public int stopInvocations() {
    return stopInvocations;
  }

  private String runAll(HookEvent event, List<HookSpec> specs, String toolName, JsonNode toolInput, Path cwd) {
    StringBuilder failures = new StringBuilder();
    for (HookSpec spec : specs) {
      RunResult result = run(event, spec, toolName, toolInput, cwd);
      if (result.exitCode() == 0) continue;
      if (!failures.isEmpty()) failures.append('\n');
      failures.append(result.output().isBlank()
          ? event.wireName() + " 失败，退出码 " + result.exitCode()
          : result.output());
    }
    return failures.toString();
  }

  private List<HookSpec> matching(List<HookSpec> specs, String toolName) {
    List<HookSpec> matched = new ArrayList<>();
    for (HookSpec spec : specs) {
      if (spec.match() == null || spec.match().isBlank() || spec.match().equals(toolName)) {
        matched.add(spec);
      }
    }
    return matched;
  }

  private RunResult run(HookEvent event, HookSpec spec, String toolName, JsonNode toolInput, Path cwd) {
    Path workspaceRoot = cwd == null ? workspace : cwd;
    String blocked = blockedReason(spec, workspaceRoot);
    if (blocked != null) return new RunResult(1, blocked);
    List<String> argv = argv(spec, workspaceRoot);
    Process process;
    try {
      process = sandbox.start(new SandboxRequest(
          workspaceRoot, argv, false, List.of(), List.of(), allowWorkspaceWrite));
    } catch (IOException error) {
      return new RunResult(1, error.getMessage() == null ? "钩子无法启动" : error.getMessage());
    }
    try {
      if (!writeStdin(process, event, toolName, toolInput, workspaceRoot)) {
        destroy(process);
        return new RunResult(1, "钩子超时");
      }
      CompletableFuture<String> stdout = read(process.getInputStream());
      CompletableFuture<String> stderr = read(process.getErrorStream());
      if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
        destroy(process);
        closeQuietly(process.getInputStream());
        closeQuietly(process.getErrorStream());
        return new RunResult(1, "钩子超时");
      }
      String output = truncate(joinOutput(awaitOutput(stdout, process.getInputStream()),
          awaitOutput(stderr, process.getErrorStream())));
      destroyLeftovers(process);
      return new RunResult(process.exitValue(), output);
    } catch (Exception error) {
      destroy(process);
      return new RunResult(1, error.getMessage() == null ? error.toString() : error.getMessage());
    }
  }

  private static String awaitOutput(CompletableFuture<String> future, java.io.InputStream stream) {
    try {
      return future.get(2, TimeUnit.SECONDS);
    } catch (Exception ignored) {
      closeQuietly(stream);
      if (future.isDone() && !future.isCompletedExceptionally()) {
        return future.join();
      }
      return "";
    }
  }

  private static void destroy(Process process) {
    destroyLeftovers(process);
    process.destroyForcibly();
  }

  private static void destroyLeftovers(Process process) {
    process.descendants().forEach(ProcessHandle::destroyForcibly);
  }

  private static void closeQuietly(java.io.InputStream stream) {
    if (stream == null) return;
    try {
      stream.close();
    } catch (Exception ignored) {
      // 关闭失败不影响已经判定的超时或残留输出。
    }
  }

  private String blockedReason(HookSpec spec, Path workspaceRoot) {
    String executable = executableName(spec.command());
    if ("curl".equals(executable) || "wget".equals(executable)) {
      return "钩子命令 " + executable + " 需要网络，已失败关闭";
    }
    if (List.of("sh", "bash", "python", "python3", "node").contains(executable)
        && spec.args().contains("-c")) {
      return "钩子不能通过 " + executable + " -c 执行，已失败关闭";
    }
    if (isInterpreter(executable)) {
      String script = firstScriptArg(spec.args());
      if (script == null) {
        return "钩子解释器必须启动工作区内脚本，已失败关闭";
      }
      if (!insideWorkspace(workspaceRoot, script)) {
        return "钩子脚本必须位于当前执行工作区内";
      }
    } else if (looksLikePath(spec.command()) && !insideWorkspace(workspaceRoot, spec.command())) {
      return "钩子脚本必须位于当前执行工作区内";
    }
    return null;
  }

  private List<String> argv(HookSpec spec, Path workspaceRoot) {
    List<String> argv = new ArrayList<>();
    argv.add(resolveIfPath(workspaceRoot, spec.command()));
    for (String arg : spec.args()) {
      argv.add(resolveIfPath(workspaceRoot, arg));
    }
    return argv;
  }

  private static String resolveIfPath(Path workspaceRoot, String value) {
    if (!looksLikePath(value)) return value;
    Path path = Path.of(value);
    if (!path.isAbsolute()) path = workspaceRoot.resolve(path);
    return CanonicalPath.resolve(path).toString();
  }

  private static boolean insideWorkspace(Path workspaceRoot, String value) {
    Path path = Path.of(value);
    if (!path.isAbsolute()) path = workspaceRoot.resolve(path);
    Path resolved = CanonicalPath.resolve(path);
    Path root = CanonicalPath.resolve(workspaceRoot);
    return resolved.startsWith(root);
  }

  private static boolean looksLikePath(String value) {
    return value != null && (value.contains("/") || value.contains("\\") || value.startsWith("."));
  }

  private static boolean isInterpreter(String executable) {
    return List.of("python", "python3", "node", "sh", "bash").contains(executable);
  }

  private static String firstScriptArg(List<String> args) {
    for (String arg : args) {
      if (arg != null && !arg.startsWith("-")) return arg;
    }
    return null;
  }

  private static String executableName(String command) {
    String normalized = command == null ? "" : command.trim().replace('\\', '/');
    int slash = normalized.lastIndexOf('/');
    String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
    return base.toLowerCase(Locale.ROOT);
  }

  private boolean writeStdin(Process process, HookEvent event, String toolName, JsonNode toolInput, Path cwd)
      throws Exception {
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("event", event.wireName());
    payload.put("toolName", toolName == null ? "" : toolName);
    if (toolInput == null) payload.putNull("toolInput");
    else payload.set("toolInput", toolInput);
    payload.put("cwd", cwd == null ? "" : cwd.toString());
    byte[] bytes = MAPPER.writeValueAsBytes(payload);
    CompletableFuture<Void> written = CompletableFuture.runAsync(() -> {
      try (OutputStream stdin = process.getOutputStream()) {
        stdin.write(bytes);
      } catch (IOException error) {
        throw new IllegalStateException(error);
      }
    });
    try {
      written.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
      return true;
    } catch (java.util.concurrent.TimeoutException timeout) {
      written.cancel(true);
      return false;
    } catch (Exception writeFailed) {
      // 进程可能已经退出并关闭了标准输入。继续等退出码，不把写失败当成超时。
      return true;
    }
  }

  private static CompletableFuture<String> read(java.io.InputStream stream) {
    return CompletableFuture.supplyAsync(() -> {
      try {
        return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
      } catch (Exception ignored) {
        return "";
      }
    });
  }

  private static String joinOutput(String stdout, String stderr) {
    String left = stdout == null ? "" : stdout.trim();
    String right = stderr == null ? "" : stderr.trim();
    if (left.isEmpty()) return right;
    if (right.isEmpty()) return left;
    return left + "\n" + right;
  }

  private static String truncate(String text) {
    if (text == null) return "";
    return text.length() <= MAX_OUTPUT_CHARS ? text : text.substring(0, MAX_OUTPUT_CHARS);
  }

  private List<HookSpec> parseList(JsonNode node) {
    if (node == null || node.isNull()) return List.of();
    if (!node.isArray()) {
      throw new IllegalArgumentException("钩子列表必须是数组");
    }
    List<HookSpec> specs = new ArrayList<>();
    for (JsonNode item : node) {
      String command = item.path("command").asText("").trim();
      if (command.isBlank()) throw new IllegalArgumentException("钩子命令不能为空");
      List<String> args = new ArrayList<>();
      if (item.has("args")) {
        if (!item.path("args").isArray()) throw new IllegalArgumentException("钩子 args 必须是数组");
        for (JsonNode arg : item.path("args")) args.add(arg.asText());
      }
      String match = item.path("match").asText("");
      specs.add(new HookSpec(match, command, List.copyOf(args)));
    }
    return List.copyOf(specs);
  }

  private record HookSpec(String match, String command, List<String> args) {
  }

  private record RunResult(int exitCode, String output) {
  }
}
