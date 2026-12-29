package com.agentcode.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.config.ConfigLoader;
import com.agentcode.context.ContextStats;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ProviderUsage;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.ModelAdapterFactory;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.reflection.ExperienceChainStore;
import com.agentcode.reflection.ExperienceRecorder;
import com.agentcode.reflection.ReflectionService;
import com.agentcode.context.RepoMapService;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.evaluation.SessionStrategyState;
import com.agentcode.evaluation.SessionStrategyStore;
import com.agentcode.evaluation.StrategySnapshot;
import com.agentcode.instructions.InstructionLoader;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.mcp.McpMergeResult;
import com.agentcode.mcp.McpServerStatus;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.git.GitQueryService;
import com.agentcode.git.GitWorktreeService;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeChangeResult;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.session.SessionWorkspace;
import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.sandbox.SandboxLabels;
import com.agentcode.session.SessionStore;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.todo.TodoStore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 单进程 Web 界面，复用 AgentCode 的 Java 运行时。
 */
public final class AgentCodeWebServer implements AutoCloseable {
    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    /**
     * 绑定到同一个工作区目录的全部运行时对象。
     */
    public record Workspace(java.nio.file.Path cwd, RuntimeConfig runtime, ToolRegistry tools,
                            ModelAdapter model, PermissionManager permissions, GitCheckpointService checkpointService,
                            SystemPromptAssembler promptAssembler, RepoMapService repoMapService,
                            SessionMcpCatalog mcpCatalog, com.agentcode.context.SymbolIndexService symbolIndexService) {
        public Workspace(java.nio.file.Path cwd, RuntimeConfig runtime, ToolRegistry tools,
                         ModelAdapter model, PermissionManager permissions) {
            this(cwd, runtime, tools, model, permissions, new GitCheckpointService());
        }

        public Workspace(java.nio.file.Path cwd, RuntimeConfig runtime, ToolRegistry tools,
                         ModelAdapter model, PermissionManager permissions, GitCheckpointService checkpointService) {
            this(cwd, runtime, tools, model, permissions, checkpointService, null, null, null);
        }

        public Workspace(java.nio.file.Path cwd, RuntimeConfig runtime, ToolRegistry tools,
                         ModelAdapter model, PermissionManager permissions, GitCheckpointService checkpointService,
                         SystemPromptAssembler promptAssembler, RepoMapService repoMapService) {
            this(cwd, runtime, tools, model, permissions, checkpointService, promptAssembler, repoMapService, null);
        }

        public Workspace(java.nio.file.Path cwd, RuntimeConfig runtime, ToolRegistry tools,
                         ModelAdapter model, PermissionManager permissions, GitCheckpointService checkpointService,
                         SystemPromptAssembler promptAssembler, RepoMapService repoMapService,
                         SessionMcpCatalog mcpCatalog) {
            this(cwd, runtime, tools, model, permissions, checkpointService, promptAssembler, repoMapService,
                    mcpCatalog, null);
        }
    }

    /**
     * 构建新的工作区绑定；启动和进程内切换工作区时使用。
     */
    public interface WorkspaceFactory {
        Workspace create(java.nio.file.Path cwd);
    }

    private volatile java.nio.file.Path cwd;
    private volatile RuntimeConfig runtime;
    /**
     * 启动参数 {@code --mock}。显示名和保存设置后的适配器都要尊重它。
     */
    private volatile boolean mockFlag;
    private volatile ToolRegistry tools;
    private volatile ModelAdapter model;
    private volatile PermissionManager permissions;
    private volatile GitCheckpointService checkpointService;
    private volatile SystemPromptAssembler promptAssembler;
    private volatile RepoMapService repoMapService;
    private volatile com.agentcode.context.SymbolIndexService symbolIndexService;
    private volatile SessionMcpCatalog mcpCatalog;
    private final WebPermissionBroker permissionBroker = new WebPermissionBroker();
    private final WebFileReviewBroker reviewBroker = new WebFileReviewBroker();
    private final WebPlanConfirmBroker planConfirmBroker = new WebPlanConfirmBroker();
    private final WebDeliveryConfirmBroker deliveryConfirmBroker = new WebDeliveryConfirmBroker();
    private volatile com.agentcode.model.RoleModelRegistry roleModels;
    private volatile com.agentcode.context.ProjectMapService projectMapService;
    private final WebSecretReadBroker secretReadBroker = new WebSecretReadBroker();
    private final WebCommandApprovalBroker commandApprovalBroker = new WebCommandApprovalBroker();
    private volatile SessionStore sessions;
    private volatile GitWorktreeService worktrees;
    private final WorkspaceFactory factory;
    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();
    private final Map<OutputStream, Object> subscribers = new ConcurrentHashMap<>();
    private final ExecutorService turns = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "agentcode-web-turn");
        t.setDaemon(true);
        return t;
    });
    private final java.util.concurrent.ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "agentcode-web-liveness");
                t.setDaemon(true);
                return t;
            });
    private final java.util.concurrent.atomic.AtomicLong clientEpoch = new java.util.concurrent.atomic.AtomicLong();
    private volatile boolean exitWhenNoClients;
    private HttpServer server;
    private AgentMode startupMode;

    public AgentCodeWebServer(Workspace initial, WorkspaceFactory factory) {
        this.factory = factory;
        bind(initial);
        this.permissionBroker.onRequest(approval -> publish("permission_request", approval.sessionId(),
                permissionJson(approval)));
        this.reviewBroker.onRequest(review -> publish("review_requested", review.sessionId(),
                reviewJson(review)));
        this.planConfirmBroker.onRequest(confirm -> publish("plan_confirm_requested", confirm.sessionId(),
                planConfirmJson(confirm)));
        this.deliveryConfirmBroker.onRequest(confirm -> publish("delivery_confirm_requested", confirm.sessionId(),
                deliveryConfirmJson(confirm)));
        this.secretReadBroker.onRequest(read -> publish("secret_read_requested", read.sessionId(),
                secretReadJson(read)));
        this.commandApprovalBroker.onRequest(approval -> publish("command_approval_requested", approval.sessionId(),
                commandApprovalJson(approval)));
    }

    /**
     * 启动参数里的 {@code --mode} 覆盖已恢复会话和随后新建的会话，并写入会话文件。
     */
    public void applyStartupMode(AgentMode mode) {
        this.startupMode = mode;
    }

    /**
     * 启动参数 {@code --mock}。界面显示 Mock，保存设置后仍走 Mock 适配器。
     */
    public void applyMockFlag(boolean mockFlag) {
        this.mockFlag = mockFlag;
        this.roleModels = new com.agentcode.model.RoleModelRegistry(this.runtime, this.tools, mockFlag, this.model);
    }

    /**
     * 客户端壳模式：最后一个 Web 客户端断开并超过宽限期后退出。
     */
    public void enableClientExit() {
        this.exitWhenNoClients = true;
    }

    private void clientDisconnected() {
        if (!exitWhenNoClients) return;
        long epoch = clientEpoch.incrementAndGet();
        scheduler.schedule(() -> {
            if (exitWhenNoClients && clientEpoch.get() == epoch && subscribers.isEmpty()) {
                System.out.println("AgentCode 客户端已断开，正在退出…");
                System.exit(0);
            }
        }, 5, java.util.concurrent.TimeUnit.SECONDS);
    }

    public AgentCodeWebServer(java.nio.file.Path cwd, RuntimeConfig runtime, ToolRegistry tools,
                              ModelAdapter model, PermissionManager permissions) {
        this(new Workspace(cwd, runtime, tools, model, permissions),
                workspace -> new Workspace(workspace, runtime, tools, model, permissions));
    }

    private void bind(Workspace workspace) {
        this.cwd = CanonicalPath.resolve(workspace.cwd());
        this.runtime = workspace.runtime();
        this.tools = workspace.tools();
        this.model = workspace.model();
        this.permissions = workspace.permissions();
        this.checkpointService = workspace.checkpointService() == null
                ? new GitCheckpointService()
                : workspace.checkpointService();
        this.promptAssembler = workspace.promptAssembler();
        this.repoMapService = workspace.repoMapService();
        this.symbolIndexService = workspace.symbolIndexService();
        this.mcpCatalog = workspace.mcpCatalog();
        this.roleModels = new com.agentcode.model.RoleModelRegistry(this.runtime, this.tools, mockFlag, this.model);
        this.projectMapService = new com.agentcode.context.ProjectMapService(this.repoMapService);
        this.sessions = new SessionStore(this.cwd);
        this.worktrees = new GitWorktreeService(this.cwd);
    }

    public synchronized int start(int requestedPort) throws IOException {
        if (server != null) return server.getAddress().getPort();
        loadPersistedSessions();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", Math.max(0, requestedPort)), 0);
        server.createContext("/", this::handle);
        server.setExecutor(turns);
        server.start();
        return server.getAddress().getPort();
    }

    private void loadPersistedSessions() {
        try {
            for (SessionStore.SessionSummary summary : sessions.list()) {
                Conversation c = new Conversation(summary.id());
                c.title = summary.title();
                c.titleLocked = true;
                c.parentSessionId = summary.parentSessionId();
                c.forkBoundary = summary.forkBoundary();
                if (summary.worktreePath() != null) {
                    Path storedPath = CanonicalPath.resolve(Path.of(summary.worktreePath()));
                    try {
                        c.executionCwd = SessionWorkspace.resolve(this.cwd, summary);
                    } catch (RuntimeException unavailable) {
                        c.worktreeUnavailable = true;
                    }
                    c.worktreePath = storedPath;
                    c.gitBranch = summary.gitBranch();
                    c.baseCommit = summary.baseCommit();
                }
                bindStrategy(c);
                c.messages.add(new ChatMessage.SystemMessage(systemPrompt(c)));
                List<ChatMessage> loaded = sessions.load(summary.id());
                c.messages.addAll(loaded);
                for (ChatMessage message : loaded) {
                    if (message instanceof ChatMessage.UserMessage) c.turns++;
                    if (message instanceof ChatMessage.AssistantToolCallMessage) c.toolCalls++;
                    if (message instanceof ChatMessage.ToolResultMessage result && result.isError()) c.errors++;
                    if (message instanceof ChatMessage.ContextSummaryMessage) c.compactions++;
                }
                c.savedCount = c.messages.size();
                c.trace.addAll(loadEvaluationTrace(summary.id()));
                restoreMode(c);
                restoreDelivery(c);
                applyStartupModeTo(c);
                conversations.putIfAbsent(summary.id(), c);
            }
        } catch (Exception ignored) {
            // 损坏的历史会话不能阻止 Web UI 启动。
        }
    }

    public int port() {
        return server == null ? -1 : server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = URI.create(exchange.getRequestURI().toString()).getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/".equals(path)) {
                resource(exchange, "web/index.html", "text/html; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/app.js".equals(path)) {
                resource(exchange, "web/app.js", "text/javascript; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/styles.css".equals(path)) {
                resource(exchange, "web/styles.css", "text/css; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/icons.svg".equals(path)) {
                resource(exchange, "web/icons.svg", "image/svg+xml; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && RICH_ASSETS.contains(path)) {
                resource(exchange, "web" + path, path.endsWith(".js")
                        ? "text/javascript; charset=utf-8" : "text/plain; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/vendor/chart.umd.min.js".equals(path)) {
                resource(exchange, "web/vendor/chart.umd.min.js", "text/javascript; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/vendor/CHART_JS_LICENSE.txt".equals(path)) {
                resource(exchange, "web/vendor/CHART_JS_LICENSE.txt", "text/plain; charset=utf-8");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/state".equals(path)) {
                json(exchange, state());
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/fs/dirs".equals(path)) {
                json(exchange, listDirectories(queryParameter(exchange.getRequestURI().getRawQuery(), "path")));
                return;
            }
            if ("POST".equals(exchange.getRequestMethod()) && "/api/workspace/switch".equals(path)) {
                json(exchange, switchWorkspace(MAPPER.readTree(exchange.getRequestBody())));
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/settings".equals(path)) {
                json(exchange, settings());
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/worktrees".equals(path)) {
                json(exchange, worktreeState());
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/worktrees/graph".equals(path)) {
                json(exchange, worktreeGraphJson());
                return;
            }
            if (path.startsWith("/api/command-approvals/") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/command-approvals/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                try {
                    var approval = commandApprovalBroker.resolve(id, parseCommandApproval(body));
                    publish("command_approval_resolved", approval.sessionId(),
                            MAPPER.createObjectNode().put("requestId", id).put("allowed", body.path("commandAllowed").asBoolean(false)));
                    json(exchange, MAPPER.createObjectNode().put("ok", true));
                } catch (IllegalArgumentException missing) {
                    error(exchange, 404, missing.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/secret-reads/") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/secret-reads/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                try {
                    var read = secretReadBroker.resolve(id, body.path("allowed").asBoolean(false));
                    publish("secret_read_resolved", read.sessionId(),
                            MAPPER.createObjectNode().put("requestId", id).put("allowed", body.path("allowed").asBoolean(false)));
                    json(exchange, MAPPER.createObjectNode().put("ok", true));
                } catch (IllegalArgumentException missing) {
                    error(exchange, 404, missing.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/delivery-confirms/") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/delivery-confirms/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                try {
                    var choice = parseDeliveryConfirmChoice(body.path("choice").asText(""));
                    var confirm = deliveryConfirmBroker.resolve(id, choice);
                    publish("delivery_confirm_resolved", confirm.sessionId(),
                            MAPPER.createObjectNode().put("requestId", id).put("choice", choice.name()));
                    json(exchange, MAPPER.createObjectNode().put("ok", true));
                } catch (IllegalArgumentException missing) {
                    error(exchange, 404, missing.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/plan-confirms/") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/plan-confirms/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                try {
                    PlanConfirmChoice choice = parsePlanConfirmChoice(body.path("choice").asText(""));
                    var confirm = planConfirmBroker.resolve(id, choice);
                    publish("plan_confirm_resolved", confirm.sessionId(),
                            MAPPER.createObjectNode().put("requestId", id).put("choice", choice.name()));
                    json(exchange, MAPPER.createObjectNode().put("ok", true));
                } catch (IllegalArgumentException missing) {
                    error(exchange, 404, missing.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/reviews/") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/reviews/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                try {
                    var review = reviewBroker.resolve(id, body.path("accepted").asBoolean(false),
                            body.path("feedback").asText(""));
                    publish("review_resolved", review.sessionId(),
                            MAPPER.createObjectNode().put("requestId", id).put("accepted", body.path("accepted").asBoolean(false)));
                    json(exchange, MAPPER.createObjectNode().put("ok", true));
                } catch (IllegalArgumentException missing) {
                    error(exchange, 404, missing.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/permissions/") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/permissions/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                try {
                    PermissionDecision decision = PermissionDecision.valueOf(body.path("decision").asText(""));
                    WebPermissionBroker.AutoPolicy policy = WebPermissionBroker.AutoPolicy.valueOf(
                            body.path("autoPolicy").asText("ASK"));
                    var approval = permissionBroker.resolve(id, decision, body.path("feedback").asText(""), policy);
                    publish("permission_resolved", approval.sessionId(),
                            MAPPER.createObjectNode().put("requestId", id).put("decision", decision.name()));
                    json(exchange, MAPPER.createObjectNode().put("ok", true));
                } catch (IllegalArgumentException invalid) {
                    error(exchange, 400, invalid.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/sessions/") && path.contains("/git/")) {
                handleGit(exchange, path);
                return;
            }
            if ("POST".equals(exchange.getRequestMethod()) && "/api/settings".equals(path)) {
                try {
                    json(exchange, updateSettings(MAPPER.readTree(exchange.getRequestBody())));
                } catch (IllegalArgumentException invalid) {
                    error(exchange, 400, invalid.getMessage());
                }
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/files/content".equals(path)) {
                String requested = queryParameter(exchange.getRequestURI().getRawQuery(), "path");
                String sessionId = queryParameter(exchange.getRequestURI().getRawQuery(), "sessionId");
                try {
                    Path workspace = workspaceFor(sessionId);
                    ToolContext previewContext = new ToolContext(workspace, new PermissionManager(workspace))
                            .withSecretReadPrompt(sessionId == null || sessionId.isBlank()
                                    ? com.agentcode.fs.RejectingSecretReadPrompt.INSTANCE
                                    : secretReadBroker.promptFor(sessionId));
                    String content = WorkspaceFileService.readText(workspace, requested, previewContext);
                    ObjectNode preview = MAPPER.createObjectNode().put("path", requested).put("content", content);
                    if (requested != null && requested.toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
                        preview.put("renderedHtml", MarkdownService.render(content));
                    }
                    json(exchange, preview);
                } catch (IllegalArgumentException denied) {
                    error(exchange, 400, previewError(denied.getMessage()));
                }
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/todos".equals(path)) {
                json(exchange, todos(queryParameter(exchange.getRequestURI().getRawQuery(), "sessionId")));
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/evaluation".equals(path)) {
                String query = exchange.getRequestURI().getRawQuery();
                json(exchange, evaluation("project".equals(queryParameter(query, "scope")), queryParameter(query, "sessionId")));
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/reflections".equals(path)) {
                String query = exchange.getRequestURI().getRawQuery();
                json(exchange, reflections("project".equals(queryParameter(query, "scope")), queryParameter(query, "sessionId")));
                return;
            }
            if (path.startsWith("/api/todos/") && "POST".equals(exchange.getRequestMethod())) {
                String todoId = path.substring("/api/todos/".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                String operation = body.path("operation").asText("");
                String sessionId = body.path("sessionId").asText("");
                TodoStore store = new TodoStore(workspaceFor(sessionId));
                Object result = switch (operation) {
                    case "complete" -> store.update(todoId, "completed", null);
                    case "restore" -> store.update(todoId, "pending", null);
                    case "delete" -> store.delete(todoId) ? Boolean.TRUE : null;
                    default -> null;
                };
                if (result == null) {
                    error(exchange, 404, "todo not found or operation invalid");
                    return;
                }
                publish("todo_changed", sessionId, MAPPER.createObjectNode().put("operation", operation).put("todoId", todoId));
                json(exchange, todos(sessionId));
                return;
            }
            if ("GET".equals(exchange.getRequestMethod()) && "/api/events".equals(path)) {
                events(exchange);
                return;
            }
            if ("POST".equals(exchange.getRequestMethod()) && "/api/sessions".equals(path)) {
                json(exchange, createSession());
                return;
            }
            if (path.startsWith("/api/sessions/") && path.indexOf('/', "/api/sessions/".length()) < 0
                    && "DELETE".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length());
                boolean force = Boolean.parseBoolean(queryParameter(exchange.getRequestURI().getRawQuery(), "force"));
                try {
                    json(exchange, deleteSession(id, force));
                } catch (IllegalStateException conflict) {
                    error(exchange, 409, conflict.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/mode") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/mode".length());
                try {
                    json(exchange, switchMode(id, MAPPER.readTree(exchange.getRequestBody())));
                } catch (IllegalStateException conflict) {
                    error(exchange, 409, conflict.getMessage());
                } catch (IllegalArgumentException invalid) {
                    error(exchange, 400, invalid.getMessage());
                }
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/fork") && "POST".equals(exchange.getRequestMethod())) {
                String parentId = path.substring("/api/sessions/".length(), path.length() - "/fork".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                json(exchange, forkSession(parentId, body.path("title").asText(""),
                        body.path("isolated").asBoolean(false), body.path("baseRef").asText(""),
                        body.path("branchName").asText("")));
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/rename") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/rename".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                json(exchange, renameSession(id, body.path("title").asText("")));
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/transcript") && "GET".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/transcript".length());
                json(exchange, transcript(id));
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/mcp") && "GET".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/mcp".length());
                Conversation c = conversation(id);
                if (c == null) {
                    error(exchange, 404, "session not found: " + id);
                    return;
                }
                json(exchange, mcpStatus(c));
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/files") && "GET".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/files".length());
                json(exchange, files(id));
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/trace") && "GET".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/trace".length());
                trace(exchange, id);
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/messages") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/messages".length());
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                String content = body.path("content").asText("").trim();
                if (content.isBlank()) {
                    error(exchange, 400, "content is required");
                    return;
                }
                Conversation target = conversation(id);
                if (target == null) {
                    error(exchange, 404, "session not found");
                    return;
                }
                if (!workspaceAvailable(target)) {
                    error(exchange, 409, "会话绑定的 Git Worktree 已不存在或未注册，请先恢复该 Worktree");
                    return;
                }
                if (!startTurn(id, content)) {
                    error(exchange, 409, "Agent 正在执行当前任务，请等待结束后再发送");
                    return;
                }
                json(exchange, ok("accepted", id));
                return;
            }
            if (path.startsWith("/api/sessions/") && path.endsWith("/cancel") && "POST".equals(exchange.getRequestMethod())) {
                String id = path.substring("/api/sessions/".length(), path.length() - "/cancel".length());
                try {
                    json(exchange, cancelTurn(id));
                } catch (IllegalArgumentException missing) {
                    error(exchange, 404, missing.getMessage());
                } catch (IllegalStateException idle) {
                    error(exchange, 409, idle.getMessage());
                }
                return;
            }
            error(exchange, 404, "not found");
        } catch (Exception e) {
            String message = e instanceof AccessDeniedException denied
                    ? "会话目录不可写：" + denied.getFile() + "。请检查 .agentcode 目录权限或以正常用户权限重新启动 AgentCode。"
                    : (e.getMessage() == null ? e.toString() : e.getMessage());
            error(exchange, 500, message);
        }
    }

    private synchronized ObjectNode createSession() {
        Conversation draft = conversations.values().stream()
                .filter(this::isBlankRootDraft)
                .max(Comparator.comparing(conversation -> conversation.updatedAt))
                .orElse(null);
        if (draft != null) {
            applyStartupModeTo(draft);
            return state().put("active", draft.id);
        }

        String id = UUID.randomUUID().toString().substring(0, 8);
        Conversation c = new Conversation(id);
        c.title = "新会话";
        bindStrategy(c);
        c.messages.add(new ChatMessage.SystemMessage(systemPrompt(c)));
        applyStartupModeTo(c);
        conversations.put(id, c);
        persistMode(c);
        restoreDelivery(c);
        publish("session_created", id, MAPPER.createObjectNode().put("sessionId", id));
        return state().put("active", id);
    }

    private boolean isBlankRootDraft(Conversation conversation) {
        synchronized (conversation) {
            return conversation.parentSessionId == null
                    && !conversation.running
                    && conversation.turns == 0
                    && conversation.messages.size() == 1
                    && conversation.messages.getFirst() instanceof ChatMessage.SystemMessage;
        }
    }

    private ObjectNode settings() {
        RuntimeConfig current = runtime;
        return MAPPER.createObjectNode()
                .put("model", current.model())
                .put("displayModel", com.agentcode.config.ModelDisplay.modelName(current, mockFlag || model instanceof MockModelAdapter))
                .put("protocol", current.protocol().protocolValue())
                .put("openaiSupportsImages", current.openaiSupportsImages())
                .put("baseUrl", current.baseUrl())
                .put("maxOutputTokens", current.maxOutputTokens()).put("maxRetries", current.maxRetries())
                .put("modelTimeoutSeconds", current.modelTimeoutSeconds()).put("contextWindow", current.contextWindow())
                .put("stripThinking", current.stripThinking()).put("authConfigured", !current.authToken().isBlank())
                .put("authHint", authHint(current.authToken()))
                .put("reasoningEffort", current.reasoningEffort().protocolValue())
                .put("exploreModel", current.roles().explore().model() == null ? "" : current.roles().explore().model())
                .put("exploreModelLocked", current.roles().explore().hasOwnEndpoint());
    }

    private ObjectNode updateSettings(JsonNode body) throws Exception {
        RuntimeConfig current = runtime;
        String token = body.path("clearAuthToken").asBoolean(false) ? ""
                : body.has("authToken") && !body.path("authToken").asText().isBlank()
                  ? body.path("authToken").asText().trim() : current.authToken();
        com.agentcode.config.ModelProtocol protocol = body.has("protocol")
                ? com.agentcode.config.ModelProtocol.fromProtocolValue(body.path("protocol").asText())
                : current.protocol();
        RuntimeConfig updated = new RuntimeConfig(
                body.path("model").asText(current.model()).trim(),
                body.path("baseUrl").asText(current.baseUrl()).trim(), token,
                positive(body, "maxOutputTokens", current.maxOutputTokens()),
                nonNegative(body, "maxRetries", current.maxRetries()),
                positive(body, "modelTimeoutSeconds", current.modelTimeoutSeconds()),
                positive(body, "contextWindow", current.contextWindow()),
                body.has("stripThinking") ? body.path("stripThinking").asBoolean() : current.stripThinking(),
                protocol,
                body.has("openaiSupportsImages") ? body.path("openaiSupportsImages").asBoolean() : current.openaiSupportsImages(),
                current.roles(),
                body.hasNonNull("reasoningEffort")
                        ? com.agentcode.config.ReasoningEffort.fromProtocolValue(body.path("reasoningEffort").asText())
                        : current.hasReasoningEffort() ? current.reasoningEffort() : null);
        if (body.has("exploreModel")) {
            updated = updated.withRoles(current.roles().withExplore(
                    updatedExploreRole(current.roles().explore(), body.path("exploreModel").asText("").trim())));
        }
        ConfigLoader.writeUserSettings(updated);
        runtime = updated;
        model = ModelAdapterFactory.create(updated, tools, mockFlag);
        roleModels = new com.agentcode.model.RoleModelRegistry(updated, tools, mockFlag, model);
        com.agentcode.tools.ExploreTool.bindModel(tools, roleModels.exploreAdapter());
        return settings().put("saved", true);
    }

    private com.agentcode.model.RoleModelConfig updatedExploreRole(com.agentcode.model.RoleModelConfig role,
                                                                   String requested) {
        String existing = role.model() == null ? "" : role.model();
        if (requested.equals(existing)) return role;
        if (role.hasOwnEndpoint()) {
            throw new IllegalArgumentException("探索模型配置了独立的地址、协议或密钥，请到配置文件修改。");
        }
        if (!requested.isEmpty()) return new com.agentcode.model.RoleModelConfig(requested, null, null, null);
        return ConfigLoader.projectDefinesExploreRole(cwd)
                ? com.agentcode.model.RoleModelConfig.SESSION : com.agentcode.model.RoleModelConfig.EMPTY;
    }

    private ArrayNode files(String id) {
        Conversation c = conversation(id);
        if (c == null) throw new IllegalArgumentException("session not found: " + id);
        requireWorkspace(c);
        ArrayNode out = MAPPER.createArrayNode();
        synchronized (c) {
            for (var file : WorkspaceFileService.collect(c.executionCwd, c.messages, c.trace)) {
                out.addObject().put("path", file.path()).put("operation", file.operation())
                        .put("exists", file.exists()).put("size", file.size()).put("modifiedAt", file.modifiedAt());
            }
        }
        return out;
    }

    private Conversation conversation(String id) {
        return conversations.get(id);
    }

    private ObjectNode renameSession(String id, String requestedTitle) throws Exception {
        Conversation c = conversation(id);
        if (c == null) throw new IllegalArgumentException("session not found: " + id);
        String title = requestedTitle == null ? "" : requestedTitle.replaceAll("\\s+", " ").trim();
        if (title.isBlank()) throw new IllegalArgumentException("title is required");
        if (title.length() > 80) throw new IllegalArgumentException("title must be 80 characters or fewer");
        synchronized (c) {
            c.title = title;
            c.titleLocked = true;
            c.updatedAt = Instant.now();
        }
        sessions.rename(id, title);
        publish("session_renamed", id, MAPPER.createObjectNode().put("title", title));
        return state().put("active", id);
    }

    private ObjectNode forkSession(String parentId, String requestedTitle, boolean isolated,
                                   String requestedBaseRef, String requestedBranch) throws Exception {
        Conversation parent = conversation(parentId);
        if (parent == null) throw new IllegalArgumentException("session not found: " + parentId);
        String id = UUID.randomUUID().toString().substring(0, 8);
        Conversation child = new Conversation(id);
        synchronized (parent) {
            child.messages = new ArrayList<>(parent.messages);
            child.savedCount = 1;
            child.parentSessionId = parentId;
            child.forkBoundary = parent.messages.size();
        }
        child.title = requestedTitle == null || requestedTitle.isBlank() ? parent.title + " · 分支" : requestedTitle.replaceAll("\\s+", " ").trim();
        if (child.title.length() > 80) throw new IllegalArgumentException("title must be 80 characters or fewer");
        child.titleLocked = true;
        GitWorktreeService.WorktreeInfo createdWorktree = null;
        if (isolated) {
            String baseRef = requestedBaseRef == null || requestedBaseRef.isBlank()
                    ? (parent.gitBranch == null || parent.gitBranch.isBlank() ? "HEAD" : parent.gitBranch)
                    : requestedBaseRef;
            createdWorktree = worktrees.create(id, baseRef, requestedBranch);
            child.executionCwd = createdWorktree.path();
            child.worktreePath = createdWorktree.path();
            child.gitBranch = createdWorktree.branch();
            child.baseCommit = createdWorktree.head();
        }
        bindStrategy(child);
        if (!child.messages.isEmpty() && child.messages.getFirst() instanceof ChatMessage.SystemMessage) {
            child.messages.set(0, new ChatMessage.SystemMessage(systemPrompt(child)));
        }
        // 分叉标记和复制的会话记录一起持久化。系统
        // 提示词在加载时重建，这里故意跳过。
        try {
            persistMode(parent);
            persistDelivery(parent);
            sessions.createFork(id, parentId, child.forkBoundary, child.title, child.messages, 1,
                    child.worktreePath == null ? null : child.worktreePath.toString(), child.gitBranch,
                    child.baseCommit);
            com.agentcode.session.EvidenceLedger.fork(sessions.sessionDirectory(), parentId, id, child.executionCwd);
            restoreMode(child);
            restoreDelivery(child);
        } catch (Exception error) {
            if (createdWorktree != null) worktrees.rollbackCreated(createdWorktree);
            throw error;
        }
        conversations.put(id, child);
        publish("session_forked", id, MAPPER.createObjectNode().put("parentSessionId", parentId)
                .put("forkBoundary", child.forkBoundary).put("isolated", isolated));
        return state().put("active", id);
    }

    private synchronized ObjectNode deleteSession(String id, boolean force) throws Exception {
        Conversation target = conversation(id);
        if (target == null) throw new IllegalArgumentException("session not found: " + id);
        if (target.running) throw new IllegalStateException("Agent 正在运行，无法删除当前会话");
        if (conversations.values().stream().anyMatch(item -> id.equals(item.parentSessionId))) {
            throw new IllegalStateException("该会话仍有子分支，请先删除最末端的子会话");
        }
        String parentId = target.parentSessionId;
        boolean skippedLegacyWorktree = skipUnmanagedWorktree(target);
        if (!skippedLegacyWorktree) {
            if (target.worktreePath != null && java.nio.file.Files.exists(target.worktreePath)) {
                worktrees.deleteManaged(target.worktreePath, force);
            } else if (target.worktreePath != null && target.gitBranch != null) {
                worktrees.deleteManagedBranch(target.gitBranch, force);
            }
        }
        sessions.delete(id);
        new com.agentcode.evaluation.TurnMetricsStore(sessions.sessionDirectory()).delete(id);
        conversations.remove(id);
        publish("session_deleted", id, MAPPER.createObjectNode().put("force", force));
        String next = parentId != null && conversations.containsKey(parentId) ? parentId
                : conversations.values().stream().max(Comparator.comparing(item -> item.updatedAt))
                .map(item -> item.id).orElse("");
        ObjectNode response = state().put("active", next);
        if (skippedLegacyWorktree) {
            response.put("notice", "会话已删除。旧工作区需自行用 Git 清理。");
        }
        return response;
    }

    /**
     * 旧分支不再由产品删除。跳过工作区清理，只让调用方删除会话记录。
     */
    private static boolean skipUnmanagedWorktree(Conversation target) {
        if (target.worktreePath == null && (target.gitBranch == null || target.gitBranch.isBlank())) {
            return false;
        }
        return target.gitBranch == null || !target.gitBranch.startsWith("agentcode/");
    }

    private synchronized boolean startTurn(String id, String content) {
        Conversation c = conversation(id);
        final int turnStartIndex;
        synchronized (c) {
            if (c.running) return false;
            c.awaitingUserQuestion = null;
            c.cancelRequested = false;
            turnStartIndex = c.messages.size();
            c.running = true;
            c.turns++;
            c.messages.add(new ChatMessage.UserMessage(content));
            if (c.turns == 1 && !c.titleLocked) {
                c.title = titleFor(content);
                try {
                    sessions.rename(id, c.title);
                } catch (Exception ignored) {
                }
            }
            c.updatedAt = Instant.now();
        }
        publish("user_message", id, MAPPER.createObjectNode().put("content", content));
        if (c.strategy != null) {
            String turnNotice = c.strategy.noticeForUpcomingTurn().display();
            if (!turnNotice.isBlank())
                publish("strategy_notice", id, MAPPER.createObjectNode().put("text", turnNotice));
        }
        turns.submit(() -> {
            PermissionManager turnPermissions = permissions.rebind(c.executionCwd, permissionBroker.promptFor(id), c.mode,
                    commandApprovalBroker.promptFor(id), c.networkGrants);
            c.mode.bindPermissions(turnPermissions);
            c.mode.beginTurn();
            PathRuleService.defaultFor(c.executionCwd).reload(c.executionCwd);
            try {
                AgentLoopListener listener = listenerFor(id);
                AgentLoop loop = new AgentLoop(model, tools, new ToolContext(c.executionCwd, turnPermissions)
                        .withFileReviewPrompt(reviewBroker.promptFor(id))
                        .withModeController(c.mode)
                        .withPathRuleService(PathRuleService.defaultFor(c.executionCwd))
                        .withSecretReadPrompt(secretReadBroker.promptFor(id))
                        .withTestRunStore(c.testRunStore)
                        .withSupportsImages(model.supportsImages())
                        .withDeliveryController(ensureDelivery(c)),
                        128, listener, runtime.contextWindow());
                loop.setTestRunStore(c.testRunStore);
                loop.setHookService(new com.agentcode.hooks.HookService());
                loop.setMediaAttachmentResolver(new com.agentcode.tools.MediaAttachmentResolver());
                com.agentcode.tools.ExploreTool.bindMaxSteps(tools, 128);
                loop.setPlanConfirmPrompt(planConfirmBroker.promptFor(id));
                loop.setDeliveryController(ensureDelivery(c));
                loop.setDeliveryConfirmPrompt(deliveryConfirmBroker.promptFor(id));
                loop.setRoleModelRegistry(roleModels);
                loop.setProjectMapService(projectMapService);
                loop.setCheckpointService(checkpointService);
                loop.setPromptAssembler(promptAssembler);
                loop.setRepoMapService(repoMapService);
                loop.setSymbolIndexService(symbolIndexService);
                loop.setSessionMcpCatalog(mcpCatalog);
                loop.setSessionStrategyState(c.strategy);
                loop.setExperienceRecorder(c.experience);
                loop.setVerifyAfterEdit(true);
                loop.setSessionEditTracker(c.editTracker);
                loop.setEvidenceLedger(c.evidenceLedger);
                loop.setEffortSettings(runtime.reasoningEffort(), c.effortFallback);
                loop.setResponseSurface(com.agentcode.instructions.ResponseSurface.RICH);
                loop.setTurnMetricsRecorder(new com.agentcode.evaluation.TurnMetricsRecorder(
                        new com.agentcode.evaluation.TurnMetricsStore(sessions.sessionDirectory()), id));
                if (checkpointService != null) {
                    loop.setTurnReviewService(new com.agentcode.tools.TurnReviewService(checkpointService,
                            com.agentcode.tools.AcceptingTurnReviewPrompt.INSTANCE));
                }
                loop.resetCancellation();
                synchronized (c) {
                    c.runningAgentLoop = loop;
                    if (c.cancelRequested) loop.cancel();
                }
                List<ChatMessage> result = loop.runTurn(c.messages);
                synchronized (c) {
                    c.messages = new ArrayList<>(result);
                    c.awaitingUserQuestion = result.subList(Math.min(turnStartIndex, result.size()), result.size()).stream()
                            .filter(message -> message instanceof ChatMessage.ToolResultMessage tool && "ask_user".equals(tool.toolName()))
                            .map(message -> ((ChatMessage.ToolResultMessage) message).content()).filter(text -> text != null && !text.isBlank())
                            .reduce((first, second) -> second).orElse(null);
                    c.savedCount = persist(id, c);
                    c.running = false;
                    c.runningAgentLoop = null;
                }
                if (c.awaitingUserQuestion != null)
                    publish("user_question", id, MAPPER.createObjectNode().put("question", c.awaitingUserQuestion));
                var reflection = ReflectionService.reflectTurn(c.messages, model, c.executionCwd, turnStartIndex, id);
                if (c.experience != null) c.experience.completeTurn(reflection);
                if (loop.isCancelled()) publish("turn_cancelled", id, MAPPER.createObjectNode().put("sessionId", id));
                publish("turn_complete", id, MAPPER.createObjectNode().put("messages", c.messages.size()));
            } catch (Exception e) {
                synchronized (c) {
                    c.running = false;
                    c.runningAgentLoop = null;
                    c.errors++;
                }
                var failure = com.agentcode.core.TurnFailureText.from(e, runtime.authToken());
                synchronized (c) {
                    c.messages.add(new ChatMessage.AssistantMessage(failure.display()));
                    c.savedCount = persist(id, c);
                }
                ObjectNode error = MAPPER.createObjectNode()
                        .put("message", failure.reason())
                        .put("nextStep", failure.nextStep());
                publish("turn_error", id, error);
            } finally {
                c.mode.endTurn();
                persistMode(c);
                persistDelivery(c);
                permissionBroker.endTurn(id);
                reviewBroker.endTurn(id);
                planConfirmBroker.endTurn(id);
                deliveryConfirmBroker.endTurn(id);
                secretReadBroker.endTurn(id);
                commandApprovalBroker.endTurn(id);
            }
        });
        return true;
    }

    /**
     * 协作式取消当前轮。未在运行时拒绝，避免把空闲会话标成已停止。
     */
    private ObjectNode cancelTurn(String id) {
        Conversation conversation = conversation(id);
        if (conversation == null) throw new IllegalArgumentException("session not found");
        AgentLoop loop;
        synchronized (conversation) {
            if (!conversation.running) throw new IllegalStateException("当前会话没有正在执行的任务");
            conversation.cancelRequested = true;
            loop = conversation.runningAgentLoop;
        }
        if (loop != null) loop.cancel();
        permissionBroker.endTurn(id);
        reviewBroker.endTurn(id);
        planConfirmBroker.endTurn(id);
        secretReadBroker.endTurn(id);
        commandApprovalBroker.endTurn(id);
        publish("turn_cancelled", id, MAPPER.createObjectNode().put("sessionId", id));
        return ok("cancelling", id);
    }

    private AgentLoopListener listenerFor(String id) {
        Conversation owner = conversation(id);
        Path workspace = owner == null ? null : owner.executionCwd;
        StreamHtmlThrottle stream = new StreamHtmlThrottle((delta, html) -> {
            ObjectNode payload = MAPPER.createObjectNode().put("delta", delta);
            if (html == null) publish("assistant_delta", id, payload);
            else publish("assistant_delta", id, payload, payload.deepCopy().put("renderedHtml", html));
        });
        return new AgentLoopListener() {
            public void onTurnComplete(List<ChatMessage> messages, int turnStartIndex) {
                stream.reset();
            }

            public void onContextStats(ContextStats stats) {
                Conversation c = conversation(id);
                if (c != null) c.contextTokens = stats.estimatedTokens();
                publish("context_stats", id, MAPPER.createObjectNode().put("tokens", stats.estimatedTokens()).put("limit", runtime.contextWindow()));
            }

            public void onProviderUsage(ProviderUsage usage) {
                if (usage == null) return;
                publish("usage_stats", id, MAPPER.createObjectNode().put("inputTokens", usage.inputTokens()).put("outputTokens", usage.outputTokens()).put("totalTokens", usage.totalTokens()).put("cacheReadTokens", usage.cacheReadInputTokens()).put("cacheCreationTokens", usage.cacheCreationInputTokens()).put("source", usage.source() == null ? "unknown" : usage.source()));
            }

            public void onAssistantDelta(String delta) {
                stream.append(delta);
            }

            public void onThinkingDelta(String delta) {
                publish("thinking_delta", id, MAPPER.createObjectNode().put("delta", delta));
            }

            public void onProgressMessage(String content) {
                stream.reset();
                publish("progress", id, MAPPER.createObjectNode().put("content", content).put("renderedHtml", MarkdownService.render(content, workspace)));
            }

            public void onAssistantMessage(String content) {
                stream.reset();
                publish("assistant_message", id, MAPPER.createObjectNode().put("content", content).put("renderedHtml", MarkdownService.render(content, workspace)));
            }

            public void onToolStart(String name, JsonNode input) {
                stream.reset();
                Conversation c = conversation(id);
                if (c != null) c.toolCalls++;
                publish("tool_start", id, MAPPER.createObjectNode().put("name", name).set("input", input));
            }

            public void onToolResult(String name, String output, boolean error) {
                if (error) {
                    Conversation c = conversation(id);
                    if (c != null) c.errors++;
                }
                publish("tool_result", id, MAPPER.createObjectNode().put("name", name).put("error", error).put("output", truncate(output, 12000)));
            }

            public void onTestResult(TestRunResult result) {
                if (result == null) return;
                publish("test_result", id, MAPPER.createObjectNode().put("command", result.command()).put("passed", result.passed()).put("exitCode", result.exitCode()).put("summary", result.summary()).put("display", result.displayLine()));
            }

            public void onVerifyStart(String command) {
                publish("verify_start", id, MAPPER.createObjectNode().put("command", command == null ? "" : command).put("content", "正在验证：" + (command == null ? "" : command)));
            }

            public void onVerifyResult(com.agentcode.tool.VerificationOutcome outcome) {
                if (outcome == null) return;
                publish("verify_result", id, MAPPER.createObjectNode().put("status", outcome.status().name()).put("command", outcome.command()).put("summary", outcome.summary()).put("reason", outcome.reason()).put("nextStep", outcome.nextStep()).put("display", outcome.display()).put("content", outcome.display()));
            }

            public void onExploreStart(String goal) {
                publish("explore_start", id, MAPPER.createObjectNode().put("goal", goal == null ? "" : goal).put("content", "只读探索已开始"));
            }

            public void onExploreEnd(String summary) {
                publish("explore_end", id, MAPPER.createObjectNode().put("content", summary == null ? "" : summary));
            }

            public void onAutoCompact(com.agentcode.context.CompactService.CompactResult result) {
                Conversation c = conversation(id);
                if (c != null) c.compactions++;
                publish("compaction", id, MAPPER.createObjectNode().put("before", result.tokensBefore()).put("after", result.tokensAfter()));
            }

            public void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {
                publish("turn_activity", id, MAPPER.createObjectNode().put("phase", phase == null ? "" : phase).put("detail", detail == null ? "" : detail).put("toolCalls", toolCalls).put("elapsedMillis", elapsedMillis));
            }
        };
    }

    private int persist(String id, Conversation c) {
        try {
            sessions.save(id, c.messages, c.savedCount);
            return c.messages.size();
        } catch (Exception e) {
            return c.savedCount;
        }
    }

    private ObjectNode state() {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("workspace", cwd.toString()).put("contextWindow", runtime.contextWindow()).put("gitAvailable", worktrees.available()).put("model", com.agentcode.config.ModelDisplay.modelName(runtime, mockFlag || model instanceof MockModelAdapter)).put("protocol", com.agentcode.config.ModelDisplay.protocolName(runtime, mockFlag || model instanceof MockModelAdapter));
        ArrayNode list = out.putArray("sessions");
        Map<Path, GitWorktreeService.WorktreeInfo> currentWorktrees = new java.util.HashMap<>();
        for (var worktree : worktrees.list()) currentWorktrees.put(worktree.path(), worktree);
        ArrayNode worktreeItems = out.putArray("worktrees");
        currentWorktrees.values().stream().sorted(java.util.Comparator.comparing(GitWorktreeService.WorktreeInfo::current).reversed()
                        .thenComparing(item -> item.branch() == null ? "" : item.branch()))
                .forEach(item -> worktreeItems.add(worktreeJson(item)));
        out.put("rootChangedFiles", currentWorktrees.containsKey(cwd)
                ? currentWorktrees.get(cwd).changedFiles() : 0);
        ArrayNode approvals = out.putArray("pendingApprovals");
        for (var approval : permissionBroker.pending()) approvals.add(permissionJson(approval));
        ArrayNode reviews = out.putArray("pendingReviews");
        for (var review : reviewBroker.pending()) reviews.add(reviewJson(review));
        ArrayNode planConfirms = out.putArray("pendingPlanConfirm");
        for (var confirm : planConfirmBroker.pending()) planConfirms.add(planConfirmJson(confirm));
        ArrayNode deliveryConfirms = out.putArray("pendingDeliveryConfirm");
        for (var confirm : deliveryConfirmBroker.pending()) deliveryConfirms.add(deliveryConfirmJson(confirm));
        if (roleModels != null) out.put("roles", roleModels.rolesSummary());
        ArrayNode secretReads = out.putArray("pendingSecretReads");
        for (var read : secretReadBroker.pending()) secretReads.add(secretReadJson(read));
        ArrayNode commandApprovals = out.putArray("pendingCommandApproval");
        for (var approval : commandApprovalBroker.pending()) commandApprovals.add(commandApprovalJson(approval));
        conversations.values().stream().sorted((a, b) -> b.id.compareTo(a.id)).forEach(c -> list.add(sessionJson(c, currentWorktrees)));
        ObjectNode metrics = out.putObject("metrics");
        int turns = 0, toolsCount = 0, errors = 0, compactions = 0, tokens = 0;
        for (Conversation c : conversations.values()) {
            turns += c.turns;
            toolsCount += c.toolCalls;
            errors += c.errors;
            compactions += c.compactions;
            tokens += c.contextTokens;
        }
        metrics.put("turns", turns).put("toolCalls", toolsCount).put("errors", errors).put("compactions", compactions).put("contextTokens", tokens);
        return out;
    }

    private ObjectNode sessionJson(Conversation c, Map<Path, GitWorktreeService.WorktreeInfo> currentWorktrees) {
        synchronized (c) {
            ObjectNode n = MAPPER.createObjectNode().put("id", c.id).put("title", c.title).put("running", c.running).put("turns", c.turns).put("toolCalls", c.toolCalls).put("errors", c.errors).put("compactions", c.compactions).put("contextTokens", c.contextTokens).put("messageCount", c.messages.size()).put("updatedAt", c.updatedAt.toString()).put("executionCwd", c.executionCwd.toString()).put("mode", c.mode.current().name()).put("modeLabel", c.mode.current().label()).put("sandboxLabel", SandboxLabels.current());
            if (c.strategy != null) {
                n.put("strategyIdleNotice", c.strategy.lastIdleNotice()).put("strategyTurnNotice", c.strategy.lastTurnNotice());
            }
            if (c.awaitingUserQuestion != null) n.put("awaitingUserQuestion", c.awaitingUserQuestion);
            if (c.parentSessionId != null) n.put("parentSessionId", c.parentSessionId);
            if (c.forkBoundary != null) n.put("forkBoundary", c.forkBoundary);
            if (c.worktreePath != null) {
                n.put("worktreePath", c.worktreePath.toString()).put("gitBranch", c.gitBranch == null ? "" : c.gitBranch).put("baseCommit", c.baseCommit == null ? "" : c.baseCommit);
                var info = currentWorktrees.get(c.worktreePath);
                n.put("worktreeAvailable", info != null);
                if (info != null) n.put("changedFiles", info.changedFiles()).put("head", info.head());
            }
            if (c.delivery != null) {
                var snap = c.delivery.snapshot();
                n.put("deliveryActive", snap.active()).put("deliveryTask", snap.taskShortName()).put("deliveryStage", snap.stage().label()).put("deliveryDocStatus", snap.docStatus().label());
                if (c.delivery.currentRole() != null && roleModels != null) {
                    n.put("deliveryRole", c.delivery.currentRole().label()).put("deliveryModel", roleModels.displayName(c.delivery.currentRole()));
                }
                if (!snap.acceptanceItems().isEmpty()) {
                    var items = n.putArray("acceptanceItems");
                    for (var item : snap.acceptanceItems()) {
                        items.add(MAPPER.createObjectNode().put("index", item.index()).put("text", item.text()).put("result", item.result()));
                    }
                }
            }
            return n;
        }
    }

    private synchronized ObjectNode switchMode(String id, JsonNode body) {
        Conversation c = conversation(id);
        if (c == null) throw new IllegalArgumentException("session not found: " + id);
        AgentMode next = AgentMode.fromCommandName(body.path("mode").asText(""));
        if (next == null) {
            try {
                next = AgentMode.valueOf(body.path("mode").asText("").trim().toUpperCase());
            } catch (Exception ignored) {
                throw new IllegalArgumentException("无法识别的模式");
            }
        }
        ModeChangeResult result;
        synchronized (c) {
            if (c.running) throw new IllegalStateException("本轮仍在进行，请先停止或等待本轮结束再切换模式。");
            result = c.mode.switchIdle(next);
        }
        if (!result.changed()) throw new IllegalStateException(result.message());
        persistMode(c);
        publish("mode_changed", id, MAPPER.createObjectNode().put("mode", c.mode.current().name())
                .put("modeLabel", c.mode.current().label()));
        return state().put("active", id);
    }

    private void persistMode(Conversation c) {
        try {
            sessions.appendAgentMode(c.id, c.mode.current(), c.mode.modeBeforePlan());
        } catch (Exception ignored) {
        }
    }

    private com.agentcode.delivery.DeliveryController ensureDelivery(Conversation c) {
        if (c.delivery == null) c.delivery = new com.agentcode.delivery.DeliveryController(c.executionCwd);
        return c.delivery;
    }

    private void restoreDelivery(Conversation c) {
        ensureDelivery(c);
        com.agentcode.delivery.DeliverySessionBinding.restore(c.delivery, sessions, c.id);
        com.agentcode.delivery.DeliverySessionBinding.persist(c.delivery, sessions, c.id);
    }

    private void persistDelivery(Conversation c) {
        if (c == null || c.delivery == null) return;
        try {
            String json = com.agentcode.delivery.DeliveryStateCodec.toJson(c.delivery.snapshot());
            if (!json.isBlank()) sessions.appendDeliveryState(c.id, json);
        } catch (Exception ignored) {
        }
    }

    private void applyStartupModeTo(Conversation c) {
        if (startupMode == null || c == null) return;
        c.mode.switchIdle(startupMode);
        persistMode(c);
    }

    private void restoreMode(Conversation c) {
        try {
            SessionStore.ModeSnapshot snapshot = sessions.loadMode(c.id);
            c.mode.restore(snapshot.mode(), snapshot.previousMode());
        } catch (Exception ignored) {
            c.mode.restore(AgentMode.ASK, AgentMode.ASK);
        }
        restoreDelivery(c);
    }

    private ObjectNode worktreeState() {
        ObjectNode out = MAPPER.createObjectNode().put("available", worktrees.available());
        ArrayNode items = out.putArray("worktrees");
        for (var item : worktrees.list()) items.add(worktreeJson(item));
        return out;
    }

    private ObjectNode worktreeGraphJson() {
        var graph = worktrees.graph(180);
        ObjectNode out = MAPPER.createObjectNode();
        ArrayNode nodes = out.putArray("nodes");
        for (var node : graph.nodes()) {
            ObjectNode item = nodes.addObject().put("hash", node.hash()).put("subject", node.subject())
                    .put("author", node.author()).put("timestamp", node.timestamp());
            ArrayNode parents = item.putArray("parents");
            node.parents().forEach(parents::add);
        }
        ArrayNode edges = out.putArray("edges");
        for (var edge : graph.edges()) edges.addObject().put("child", edge.child()).put("parent", edge.parent());
        ObjectNode branches = out.putObject("branches");
        graph.branches().forEach(branches::put);
        ObjectNode remoteBranches = out.putObject("remoteBranches");
        graph.remoteBranches().forEach(remoteBranches::put);
        return out;
    }

    private ObjectNode listDirectories(String requested) {
        Path base = cwd;
        if (requested != null && !requested.isBlank()) {
            try {
                Path candidate = CanonicalPath.resolve(Path.of(requested));
                if (Files.isDirectory(candidate)) base = candidate;
            } catch (Exception ignored) {
                // 路径不合法时回退到当前工作区。
            }
        }
        ObjectNode out = MAPPER.createObjectNode().put("path", base.toString());
        Path parent = base.getParent();
        if (parent != null) out.put("parent", parent.toString());
        else out.putNull("parent");
        ArrayNode roots = out.putArray("roots");
        for (File root : File.listRoots()) roots.add(root.getAbsolutePath());
        ArrayNode dirs = out.putArray("dirs");
        try (var stream = Files.list(base)) {
            stream.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(dir -> dir.getFileName().toString().toLowerCase()))
                    .forEach(dir -> {
                        ObjectNode item = dirs.addObject();
                        item.put("name", dir.getFileName().toString());
                        item.put("path", dir.toString());
                        boolean hidden = false;
                        try {
                            hidden = Files.isHidden(dir);
                        } catch (Exception ignored) {
                        }
                        item.put("hidden", hidden);
                    });
        } catch (IOException | SecurityException unreadable) {
            out.put("error", "无法读取该目录：" + (unreadable.getMessage() == null ? unreadable.getClass().getSimpleName() : unreadable.getMessage()));
        }
        return out;
    }

    private synchronized ObjectNode switchWorkspace(JsonNode body) {
        String requested = body == null ? "" : body.path("path").asText("");
        if (requested.isBlank()) throw new IllegalArgumentException("请选择一个工作区目录");
        Path selected = CanonicalPath.resolve(Path.of(requested));
        if (!Files.isDirectory(selected)) throw new IllegalArgumentException("目录不存在：" + selected);
        if (selected.equals(cwd)) throw new IllegalStateException("该目录已经是当前工作区");
        if (factory == null) throw new IllegalStateException("当前启动方式不支持切换工作区，请使用 --cwd 重新启动");
        if (conversations.values().stream().anyMatch(conversation -> conversation.running)) {
            throw new IllegalStateException("Agent 正在工作，请等待本轮结束后再切换工作区");
        }
        bind(factory.create(selected));
        conversations.clear();
        permissionBroker.reset();
        loadPersistedSessions();
        broadcast("workspace_changed", MAPPER.createObjectNode().put("workspace", cwd.toString()));
        return MAPPER.createObjectNode().put("ok", true).put("workspace", cwd.toString()).put("message", "已切换到工作区：" + cwd);
    }

    private void handleGit(HttpExchange exchange, String path) throws IOException {
        String remainder = path.substring("/api/sessions/".length());
        int marker = remainder.indexOf("/git/");
        if (marker <= 0) {
            error(exchange, 404, "not found");
            return;
        }
        String sessionId = remainder.substring(0, marker);
        String operation = remainder.substring(marker + "/git/".length());
        Conversation conversation = conversation(sessionId);
        if (conversation == null) {
            error(exchange, 404, "session not found");
            return;
        }
        try {
            Path worktree = workspaceFor(sessionId);
            if ("init".equals(operation) && "POST".equals(exchange.getRequestMethod())) {
                if (conversation.running)
                    throw new IllegalStateException("Agent 正在使用该工作区，请等待本轮结束后再初始化 Git");
                worktrees.init();
                publish("git_initialized", sessionId, MAPPER.createObjectNode().put("path", worktree.toString()));
                json(exchange, MAPPER.createObjectNode().put("ok", true).put("message", "已初始化本地 Git 仓库"));
                return;
            }
            if ("status".equals(operation) && "GET".equals(exchange.getRequestMethod())) {
                PathRuleService rules = GitQueryService.rulesFor(worktree);
                if (rules.enabled() && !rules.snapshot().valid()) {
                    throw new IllegalArgumentException(rules.invalidMessage());
                }
                json(exchange, gitStatusJson(worktrees.status(worktree), worktree, rules));
                return;
            }
            if ("diff".equals(operation) && "GET".equals(exchange.getRequestMethod())) {
                String file = queryParameter(exchange.getRequestURI().getRawQuery(), "path");
                boolean staged = Boolean.parseBoolean(queryParameter(exchange.getRequestURI().getRawQuery(), "staged"));
                PathRuleService rules = GitQueryService.rulesFor(worktree);
                if (rules.enabled() && !rules.snapshot().valid()) {
                    throw new IllegalArgumentException(rules.invalidMessage());
                }
                String diff = file != null && rules.isSensitive(CanonicalPath.resolve(worktree.resolve(file)))
                        ? "受保护"
                        : worktrees.diff(worktree, file, staged);
                json(exchange, MAPPER.createObjectNode().put("path", file).put("staged", staged)
                        .put("diff", diff));
                return;
            }
            if ("POST".equals(exchange.getRequestMethod())) {
                if (conversation.running)
                    throw new IllegalStateException("Agent 正在使用该工作区，请等待本轮结束后再修改 Git 状态");
                JsonNode body = MAPPER.readTree(exchange.getRequestBody());
                if ("stage".equals(operation) || "unstage".equals(operation)) {
                    List<String> files = new ArrayList<>();
                    if (body.path("paths").isArray()) for (JsonNode item : body.path("paths")) {
                        if (item.isTextual()) files.add(item.asText());
                    }
                    boolean all = body.path("all").asBoolean(false);
                    var status = "stage".equals(operation) ? worktrees.stage(worktree, files, all)
                            : worktrees.unstage(worktree, files, all);
                    publish("git_changed", sessionId, MAPPER.createObjectNode().put("operation", operation));
                    json(exchange, gitStatusJson(status, worktree, GitQueryService.rulesFor(worktree)));
                    return;
                }
                if ("commit".equals(operation)) {
                    var result = worktrees.commit(worktree, body.path("message").asText(""));
                    publish("git_changed", sessionId, MAPPER.createObjectNode().put("operation", operation));
                    json(exchange, gitResultJson(result, worktree));
                    return;
                }
                if ("push".equals(operation)) {
                    var result = worktrees.push(worktree, body.path("remote").asText(""));
                    publish("git_changed", sessionId, MAPPER.createObjectNode().put("operation", operation));
                    json(exchange, gitResultJson(result, worktree));
                    return;
                }
            }
            error(exchange, 404, "unknown git operation");
        } catch (IllegalArgumentException invalid) {
            error(exchange, 400, invalid.getMessage());
        } catch (IllegalStateException conflict) {
            error(exchange, 409, conflict.getMessage());
        }
    }

    private static ObjectNode gitResultJson(GitWorktreeService.GitOperationResult result, Path worktree) {
        ObjectNode node = gitStatusJson(result.status(), worktree, GitQueryService.rulesFor(worktree));
        node.put("ok", true).put("message", result.message());
        return node;
    }

    private static ObjectNode gitStatusJson(GitWorktreeService.GitStatus status) {
        return gitStatusJson(status, status.path(), GitQueryService.rulesFor(status.path()));
    }

    private static ObjectNode gitStatusJson(GitWorktreeService.GitStatus status, Path worktree,
                                            PathRuleService rules) {
        ObjectNode node = MAPPER.createObjectNode().put("path", status.path().toString())
                .put("branch", status.branch()).put("detached", status.detached())
                .put("upstream", status.upstream()).put("remote", status.remote())
                .put("ahead", status.ahead()).put("behind", status.behind());
        ArrayNode remotes = node.putArray("remotes");
        for (String remote : status.remotes()) remotes.add(remote);
        ArrayNode files = node.putArray("files");
        for (var file : status.files()) {
            boolean protectedFile = rules != null && rules.isSensitive(
                    CanonicalPath.resolve(worktree.resolve(file.path())));
            files.addObject().put("path", file.path())
                    .put("displayPath", protectedFile ? "受保护" : file.path())
                    .put("protected", protectedFile)
                    .put("indexStatus", file.indexStatus()).put("worktreeStatus", file.worktreeStatus())
                    .put("staged", file.staged()).put("unstaged", file.unstaged())
                    .put("untracked", file.untracked()).put("conflict", file.conflict());
        }
        return node;
    }

    private static ObjectNode worktreeJson(GitWorktreeService.WorktreeInfo item) {
        ObjectNode node = MAPPER.createObjectNode().put("path", item.path().toString())
                .put("head", item.head()).put("branch", item.branch() == null ? "" : item.branch())
                .put("detached", item.detached()).put("locked", item.locked()).put("bare", item.bare())
                .put("changedFiles", item.changedFiles()).put("current", item.current()).put("managed", item.managed())
                .put("commitSubject", item.commitSubject()).put("commitAuthor", item.commitAuthor());
        ArrayNode commits = node.putArray("recentCommits");
        for (var commit : item.recentCommits())
            commits.addObject().put("hash", commit.hash())
                    .put("subject", commit.subject()).put("author", commit.author());
        return node;
    }

    private static ObjectNode permissionJson(WebPermissionBroker.PendingApproval approval) {
        ObjectNode node = MAPPER.createObjectNode().put("id", approval.id())
                .put("sessionId", approval.sessionId()).put("kind", approval.request().kind().wireName())
                .put("summary", approval.request().summary()).put("scope", approval.request().scope())
                .put("createdAt", approval.createdAt().toString());
        ArrayNode choices = node.putArray("choices");
        for (PermissionDecision choice : approval.request().choices()) choices.add(choice.name());
        return node;
    }

    private static PlanConfirmChoice parsePlanConfirmChoice(String raw) {
        try {
            return PlanConfirmChoice.valueOf(raw == null ? "" : raw.trim());
        } catch (Exception ignored) {
            return PlanConfirmChoice.STOP;
        }
    }

    private static com.agentcode.delivery.DeliveryConfirmChoice parseDeliveryConfirmChoice(String raw) {
        try {
            return com.agentcode.delivery.DeliveryConfirmChoice.valueOf(raw == null ? "" : raw.trim());
        } catch (Exception ignored) {
            return com.agentcode.delivery.DeliveryConfirmChoice.STOP;
        }
    }

    private static CommandApprovalDecision parseCommandApproval(JsonNode body) {
        boolean allowed = body.path("commandAllowed").asBoolean(false);
        java.util.ArrayList<String> hosts = new java.util.ArrayList<>();
        if (body.path("allowedNetworkHosts").isArray()) {
            body.path("allowedNetworkHosts").forEach(item -> hosts.add(item.asText()));
        }
        java.util.ArrayList<Path> paths = new java.util.ArrayList<>();
        if (body.path("allowedOutsidePaths").isArray()) {
            body.path("allowedOutsidePaths").forEach(item -> paths.add(Path.of(item.asText())));
        }
        return new CommandApprovalDecision(allowed, hosts, body.path("allowUnparsedNetwork").asBoolean(false), paths,
                parseRemember(body.path("remember").asText("")));
    }

    private static com.agentcode.permissions.CommandRemember parseRemember(String text) {
        if (text == null || text.isBlank()) return com.agentcode.permissions.CommandRemember.NONE;
        try {
            return com.agentcode.permissions.CommandRemember.valueOf(text);
        } catch (IllegalArgumentException ignored) {
            return com.agentcode.permissions.CommandRemember.NONE;
        }
    }

    private static ObjectNode commandApprovalJson(WebCommandApprovalBroker.PendingApproval approval) {
        var request = approval.request();
        ObjectNode node = MAPPER.createObjectNode()
                .put("id", approval.id())
                .put("sessionId", approval.sessionId())
                .put("commandSignature", request == null ? "" : request.commandSignature())
                .put("needsCommandApproval", request != null && request.needsCommandApproval())
                .put("commandDanger", request == null ? "" : request.commandDanger())
                .put("needsNetwork", request != null && request.needsNetwork())
                .put("canRemember", request != null && request.canRemember())
                .put("createdAt", approval.createdAt().toString());
        var hosts = node.putArray("networkHosts");
        if (request != null) request.networkHosts().forEach(hosts::add);
        var paths = node.putArray("outsidePaths");
        if (request != null) request.outsidePaths().forEach(path -> paths.add(path.toString()));
        return node;
    }

    private static ObjectNode secretReadJson(WebSecretReadBroker.PendingRead read) {
        return MAPPER.createObjectNode()
                .put("id", read.id())
                .put("sessionId", read.sessionId())
                .put("path", read.request() == null || read.request().path() == null ? "" : read.request().path())
                .put("createdAt", read.createdAt().toString());
    }

    private static ObjectNode planConfirmJson(WebPlanConfirmBroker.PendingConfirm confirm) {
        return MAPPER.createObjectNode()
                .put("id", confirm.id())
                .put("sessionId", confirm.sessionId())
                .put("planText", confirm.request().planText() == null ? "" : confirm.request().planText())
                .put("renderedHtml", MarkdownService.render(confirm.request().planText()))
                .put("createdAt", confirm.createdAt().toString());
    }

    private static final java.util.Set<String> RICH_ASSETS = java.util.Set.of("/rich-content.js",
            "/vendor/mermaid.min.js", "/vendor/highlight.min.js",
            "/vendor/MERMAID_LICENSE.txt", "/vendor/HIGHLIGHT_JS_LICENSE.txt");

    private final Map<String, ObjectNode> confirmDocuments = new java.util.concurrent.ConcurrentHashMap<>();

    static String previewError(String message) {
        if (message == null) return "无法预览该文件";
        if (message.equals("file does not exist")) return "文件不存在，可能已被删除或移动";
        if (message.equals("file is too large to preview")) return "文件过大，无法预览";
        if (message.equals("binary files cannot be previewed")) return "二进制文件无法预览";
        if (message.equals("file is outside the workspace") || message.startsWith("Path is not allowed")) {
            return "无权读取该文件";
        }
        return message;
    }

    private ObjectNode deliveryConfirmJson(WebDeliveryConfirmBroker.PendingConfirm confirm) {
        ObjectNode json = MAPPER.createObjectNode();
        String documentPath = confirm.request().documentPath();
        if (!documentPath.isEmpty()) {
            confirmDocuments.keySet().removeIf(key -> !key.equals(confirm.id())
                    && deliveryConfirmBroker.pending().stream().noneMatch(item -> item.id().equals(key)));
            json.setAll(confirmDocuments.computeIfAbsent(confirm.id(), key -> confirmDocument(confirm)));
        }
        return json
                .put("id", confirm.id())
                .put("sessionId", confirm.sessionId())
                .put("kind", confirm.request().kind())
                .put("title", confirm.request().title())
                .put("body", confirm.request().body())
                .put("createdAt", confirm.createdAt().toString());
    }

    private ObjectNode confirmDocument(WebDeliveryConfirmBroker.PendingConfirm confirm) {
        try {
            return confirmDocument(workspaceFor(confirm.sessionId()), confirm.request().kind(),
                    confirm.request().documentPath());
        } catch (RuntimeException unavailable) {
            return MAPPER.createObjectNode().put("documentPath", confirm.request().documentPath())
                    .put("documentError", previewError(unavailable.getMessage()));
        }
    }

    static ObjectNode confirmDocument(Path workspace, String kind, String documentPath) {
        ObjectNode out = MAPPER.createObjectNode();
        try {
            if ("accept".equals(kind) && !java.nio.file.Files.exists(workspace.resolve(documentPath))) return out;
            out.put("documentPath", documentPath);
            // 两参重载不带确认提示，不会在这里弹出敏感读取确认。
            out.put("documentHtml", MarkdownService.render(WorkspaceFileService.readText(workspace, documentPath)));
        } catch (Exception unreadable) {
            out.put("documentPath", documentPath).put("documentError", previewError(unreadable.getMessage()));
        }
        return out;
    }

    private static ObjectNode reviewJson(WebFileReviewBroker.PendingReview review) {
        String diff = review.request().diff() == null ? "" : review.request().diff();
        return MAPPER.createObjectNode()
                .put("id", review.id())
                .put("sessionId", review.sessionId())
                .put("path", review.request().file().toString())
                .put("verb", review.request().verb())
                .put("diff", diff)
                .put("createdAt", review.createdAt().toString());
    }

    private ArrayNode transcript(String id) throws Exception {
        ArrayNode out = MAPPER.createArrayNode();
        Conversation c = conversation(id);
        List<String> contents = new ArrayList<>();
        if (c != null) {
            MarkdownService.FileLinks links = MarkdownService.FileLinks.forWorkspace(c.executionCwd);
            synchronized (c) {
                for (ChatMessage message : c.messages) {
                    out.add(messageJson(message, links));
                    contents.add(message instanceof ChatMessage.AssistantMessage value ? value.content() : null);
                }
            }
        } else {
            MarkdownService.FileLinks links = MarkdownService.FileLinks.forWorkspace(cwd);
            for (var entry : sessions.loadTranscript(id)) {
                ObjectNode node = MAPPER.valueToTree(entry);
                if (("assistant".equals(entry.kind()) || "progress".equals(entry.kind())) && entry.body() != null) {
                    node.put("renderedHtml", MarkdownService.render(entry.body(), links));
                }
                out.add(node);
                contents.add("assistant".equals(entry.kind()) ? entry.body() : null);
            }
        }
        if (!contents.isEmpty()) {
            var saved = new com.agentcode.evaluation.TurnMetricsStore(sessions.sessionDirectory()).read(id);
            com.agentcode.evaluation.TurnMetrics.match(contents, saved).forEach((index, metrics) -> {
                ObjectNode node = MAPPER.valueToTree(metrics);
                node.put("display", metrics.display());
                ((ObjectNode) out.get(index)).set("turnMetrics", node);
            });
        }
        return out;
    }

    private static ObjectNode messageJson(ChatMessage message, MarkdownService.FileLinks links) {
        ObjectNode node = MAPPER.valueToTree(message);
        String markdown = switch (message) {
            case ChatMessage.AssistantMessage value -> value.content();
            case ChatMessage.AssistantProgressMessage value -> value.content();
            case ChatMessage.ContextSummaryMessage value -> value.content();
            case ChatMessage.AssistantRawMessage value -> rawAssistantText(value.content());
            default -> null;
        };
        if (markdown != null && !markdown.isBlank()) {
            node.put("renderedHtml", MarkdownService.render(markdown,
                    message instanceof ChatMessage.ContextSummaryMessage ? null : links));
        }
        return node;
    }

    private static String rawAssistantText(JsonNode content) {
        if (content == null || !content.isArray()) return "";
        StringBuilder text = new StringBuilder();
        for (JsonNode block : content) {
            if ("text".equals(block.path("type").asText()) && !block.path("text").asText("").isBlank()) {
                if (!text.isEmpty()) text.append('\n');
                text.append(block.path("text").asText());
            }
        }
        return text.toString();
    }

    private ObjectNode evaluation(boolean projectScope, String sessionId) {
        ObjectNode out = MAPPER.createObjectNode().put("scope", projectScope ? "project" : "session");
        ArrayNode series = out.putArray("contextSeries");
        ArrayNode tokenSeries = out.putArray("tokenSeries");
        ArrayNode errorSeries = out.putArray("toolSuccessSeries");
        int turns = 0, tools = 0, errors = 0, compactions = 0, toolErrors = 0;
        int inputTokens = 0, outputTokens = 0, totalTokens = 0, cacheRead = 0, cacheCreation = 0, experienceHits = 0, experienceCandidates = 0, contextTokens = 0;
        List<Conversation> selected = new ArrayList<>();
        if (projectScope) selected.addAll(conversations.values());
        else {
            Conversation c = conversation(sessionId);
            if (c != null) selected.add(c);
        }
        for (Conversation c : selected)
            synchronized (c) {
                turns += c.turns;
                tools += c.toolCalls;
                errors += c.errors;
                compactions += c.compactions;
                List<ProviderUsage> usages = new ArrayList<>();
                boolean afterToolError = false, hitForError = false;
                for (ChatMessage message : c.messages) {
                    ProviderUsage usage = usageOf(message);
                    if (usage != null) usages.add(usage);
                    String text = messageText(message);
                    if (message instanceof ChatMessage.ToolResultMessage result && result.isError()) {
                        experienceCandidates++;
                        afterToolError = true;
                        hitForError = false;
                    }
                    if (afterToolError && (text.contains("[bullet:") || text.contains(".agentcode/reflections") || text.contains(".agentcode/bullets"))) {
                        if (!hitForError) experienceHits++;
                        hitForError = true;
                    }
                }
                for (ProviderUsage usage : usages) {
                    if ("unknown".equals(usage.source())) continue;
                    inputTokens += usage.inputTokens();
                    outputTokens += usage.outputTokens();
                    totalTokens += usage.totalTokens();
                    cacheRead += usage.cacheReadInputTokens();
                    cacheCreation += usage.cacheCreationInputTokens();
                }
                int traceTools = 0, traceToolErrors = 0;
                int runningTools = 0, runningToolErrors = 0, lastContextTokens = 0;
                List<JsonNode> usageEvents = new ArrayList<>();
                for (JsonNode event : c.trace) {
                    if ("usage_stats".equals(event.path("type").asText())) usageEvents.add(event);
                    if ("tool_start".equals(event.path("type").asText())) {
                        traceTools++;
                        runningTools++;
                    }
                    if ("tool_result".equals(event.path("type").asText())) {
                        if (event.path("payload").path("error").asBoolean(false)) {
                            traceToolErrors++;
                            runningToolErrors++;
                        }
                        ObjectNode point = errorSeries.addObject().put("time", event.path("time").asText(""));
                        point.put("rate", runningTools == 0 ? 1.0 : 1.0 - (double) runningToolErrors / runningTools);
                    }
                    if ("context_stats".equals(event.path("type").asText())) {
                        lastContextTokens = event.path("payload").path("tokens").asInt(0);
                        ObjectNode point = series.addObject().put("tokens", lastContextTokens);
                        point.put("time", event.path("time").asText("")).put("sessionId", c.id);
                    }
                }
                int seriesBefore = tokenSeries.size(), usageIndex = 0;
                if (!usageEvents.isEmpty()) for (JsonNode event : usageEvents) {
                    JsonNode payload = event.path("payload");
                    tokenSeries.addObject().put("time", event.path("time").asText("")).put("contextTokens", lastContextTokens)
                            .put("inputTokens", payload.path("inputTokens").asInt(0)).put("outputTokens", payload.path("outputTokens").asInt(0))
                            .put("totalTokens", payload.path("totalTokens").asInt(0)).put("cacheReadTokens", payload.path("cacheReadTokens").asInt(0))
                            .put("cacheCreationTokens", payload.path("cacheCreationTokens").asInt(0));
                }
                if (usageEvents.isEmpty()) for (JsonNode context : c.trace)
                    if ("context_stats".equals(context.path("type").asText())) {
                        ObjectNode point = tokenSeries.addObject().put("time", context.path("time").asText(""));
                        point.put("contextTokens", context.path("payload").path("tokens").asInt(0));
                        if (usageIndex < usages.size()) {
                            ProviderUsage usage = usages.get(usageIndex++);
                            point.put("inputTokens", usage.inputTokens()).put("outputTokens", usage.outputTokens()).put("totalTokens", usage.totalTokens()).put("cacheReadTokens", usage.cacheReadInputTokens()).put("cacheCreationTokens", usage.cacheCreationInputTokens());
                        } else
                            point.put("inputTokens", 0).put("outputTokens", 0).put("totalTokens", 0).put("cacheReadTokens", 0).put("cacheCreationTokens", 0);
                    }
                if (lastContextTokens == 0 && !usages.isEmpty())
                    lastContextTokens = usages.get(usages.size() - 1).inputTokens();
                if (tokenSeries.size() == seriesBefore && !usages.isEmpty()) {
                    for (ProviderUsage usage : usages)
                        tokenSeries.addObject().put("time", c.updatedAt.toString())
                                .put("contextTokens", usage.inputTokens()).put("inputTokens", usage.inputTokens())
                                .put("outputTokens", usage.outputTokens()).put("totalTokens", usage.totalTokens())
                                .put("cacheReadTokens", usage.cacheReadInputTokens()).put("cacheCreationTokens", usage.cacheCreationInputTokens());
                }
                contextTokens += lastContextTokens;
                if (traceTools > 0 || c.toolCalls == 0) {
                    tools += traceTools - c.toolCalls;
                    toolErrors += traceToolErrors;
                } else {
                    for (ChatMessage message : c.messages) {
                        if (message instanceof ChatMessage.ToolResultMessage result && result.isError()) toolErrors++;
                    }
                }
            }
        out.putObject("metrics").put("turns", turns).put("toolCalls", tools).put("errors", errors)
                .put("toolErrors", toolErrors)
                .put("toolErrorRate", tools == 0 ? 0.0 : (double) toolErrors / tools)
                .put("toolSuccessRate", tools == 0 ? 0.0 : 1.0 - (double) toolErrors / tools)
                .put("inputTokens", inputTokens).put("outputTokens", outputTokens).put("totalTokens", totalTokens)
                .put("cacheReadTokens", cacheRead).put("cacheCreationTokens", cacheCreation)
                .put("cacheHitRate", inputTokens == 0 ? 0.0 : (double) cacheRead / inputTokens)
                .put("experienceHits", experienceHits)
                .put("experienceHitRate", experienceCandidates == 0 ? 0.0 : Math.min(1.0, (double) experienceHits / experienceCandidates))
                .put("compactions", compactions).put("contextTokens", contextTokens);
        if (errorSeries.isEmpty() && tools > 0)
            errorSeries.addObject().put("time", Instant.now().toString()).put("rate", 1.0 - (double) toolErrors / tools);
        out.put("seriesAvailable", series.size() > 0);
        Conversation chainSession = conversation(sessionId);
        if (chainSession != null && chainSession.experience != null) {
            boolean inProgress;
            synchronized (chainSession) {
                inProgress = chainSession.running;
            }
            out.put("experienceChain", chainSession.experience.view(inProgress));
        } else {
            out.put("experienceChain", "还没有可查看的记录。请先完成一轮任务。");
        }
        return out;
    }

    private static ProviderUsage usageOf(ChatMessage message) {
        if (message instanceof ChatMessage.AssistantMessage m) return m.providerUsage();
        if (message instanceof ChatMessage.AssistantRawMessage m) return m.providerUsage();
        if (message instanceof ChatMessage.AssistantProgressMessage m) return m.providerUsage();
        if (message instanceof ChatMessage.AssistantToolCallMessage m) return m.providerUsage();
        return null;
    }

    private static String messageText(ChatMessage message) {
        if (message instanceof ChatMessage.SystemMessage m) return m.content();
        if (message instanceof ChatMessage.UserMessage m) return m.content();
        if (message instanceof ChatMessage.AssistantMessage m) return m.content();
        if (message instanceof ChatMessage.AssistantProgressMessage m) return m.content();
        return "";
    }

    private ObjectNode reflections(boolean projectScope, String sessionId) {
        Path workspace = projectScope ? cwd : workspaceFor(sessionId);
        Path root = workspace.resolve(".agentcode");
        ObjectNode out = MAPPER.createObjectNode().put("scope", projectScope ? "project" : "session")
                .put("storage", root.toString());
        ArrayNode reflectionItems = out.putArray("reflections");
        ArrayNode bulletItems = out.putArray("bullets");
        Path reflectionsRoot = projectScope ? root.resolve("reflections") : root.resolve("reflections").resolve("sessions").resolve(sessionId == null ? "" : sessionId);
        Path bulletsRoot = projectScope ? root.resolve("bullets") : root.resolve("bullets").resolve("sessions").resolve(sessionId == null ? "" : sessionId);
        List<com.agentcode.memory.MemoryEntry> bullets = new com.agentcode.memory.MemoryManager(bulletsRoot).list();
        for (var entry : new com.agentcode.memory.MemoryManager(reflectionsRoot).list()) {
            ObjectNode reflection = memoryJson(entry);
            bullets.stream().max(Comparator.comparingInt(bullet -> memoryPairScore(entry, bullet)))
                    .filter(bullet -> memoryPairScore(entry, bullet) > 0)
                    .ifPresent(bullet -> reflection.set("pairedBullet", memoryJson(bullet)));
            reflectionItems.add(reflection);
        }
        for (var entry : bullets) bulletItems.add(memoryJson(entry));
        if (!projectScope && reflectionItems.isEmpty() && bulletItems.isEmpty()) {
            out.put("scopeNote", "当前项目已有记录，但当前会话尚未生成独立反思/Bullet；未混入项目记录");
        }
        return out;
    }

    private static ObjectNode memoryJson(com.agentcode.memory.MemoryEntry entry) {
        return MAPPER.createObjectNode().put("id", entry.id()).put("title", entry.title())
                .put("content", entry.content()).put("renderedHtml", MarkdownService.render(entry.content()))
                .put("project", entry.project()).put("section", entry.section())
                .put("bulletId", entry.bulletId()).put("updatedAt", entry.updatedAt().toString());
    }

    private static int memoryPairScore(com.agentcode.memory.MemoryEntry reflection, com.agentcode.memory.MemoryEntry bullet) {
        String content = reflection.content() == null ? "" : reflection.content().toLowerCase();
        String lesson = bullet.content() == null ? "" : bullet.content().toLowerCase();
        if (!lesson.isBlank() && content.contains(lesson.substring(0, Math.min(60, lesson.length())))) return 100;
        int score = 0;
        for (String word : bullet.title().toLowerCase().split("[^a-z0-9]+")) {
            if (word.length() >= 4 && content.contains(word)) score++;
        }
        return score;
    }

    private ObjectNode todos(String sessionId) {
        ObjectNode out = MAPPER.createObjectNode();
        ArrayNode groups = out.putArray("groups");
        for (TodoStore.TodoGroup group : new TodoStore(workspaceFor(sessionId)).groups()) {
            ObjectNode g = groups.addObject().put("id", group.id()).put("title", group.title())
                    .put("pending", group.pendingCount()).put("inProgress", group.inProgressCount()).put("completed", group.completedCount());
            ArrayNode entries = g.putArray("entries");
            for (var item : group.entries()) entries.add(MAPPER.valueToTree(item));
        }
        return out;
    }

    private Path workspaceFor(String sessionId) {
        Conversation conversation = sessionId == null || sessionId.isBlank() ? null : conversation(sessionId);
        if (conversation == null) return cwd;
        requireWorkspace(conversation);
        return conversation.executionCwd;
    }

    private void requireWorkspace(Conversation conversation) {
        if (!workspaceAvailable(conversation)) {
            throw new IllegalStateException("会话绑定的 Git Worktree 已不存在或未注册");
        }
    }

    private boolean workspaceAvailable(Conversation conversation) {
        if (conversation.worktreePath == null) return true;
        boolean available = java.nio.file.Files.isDirectory(conversation.worktreePath)
                && worktrees.isRegistered(conversation.worktreePath);
        conversation.worktreeUnavailable = !available;
        return available;
    }

    private ObjectNode mcpStatus(Conversation conversation) {
        Path executionCwd = conversation.executionCwd;
        McpMergeResult status = mcpCatalog == null
                ? new com.agentcode.mcp.McpService(new com.agentcode.manage.ManagementStore(), executionCwd).status()
                : mcpCatalog.statusFor(executionCwd);
        ObjectNode out = MAPPER.createObjectNode().put("executionCwd", CanonicalPath.resolve(executionCwd).toString());
        ArrayNode servers = out.putArray("servers");
        for (McpServerStatus server : status.statuses()) {
            servers.addObject().put("name", server.name()).put("source", server.source())
                    .put("ok", server.ok()).put("error", server.error());
        }
        ArrayNode errors = out.putArray("errors");
        for (String error : status.errors()) errors.add(error);
        return out;
    }

    private String systemPrompt(Conversation conversation) {
        Path workspace = conversation == null ? cwd : conversation.executionCwd;
        String permissionSummary = new PermissionManager(workspace).summary();
        PathRuleService.defaultFor(workspace).reload(workspace);
        if (promptAssembler == null) {
            return InstructionLoader.systemPrompt(workspace, permissionSummary);
        }
        StrategySnapshot snapshot = conversation == null || conversation.strategy == null
                ? StrategySnapshot.NONE
                : conversation.strategy.nextTurnSnapshot();
        var hint = new com.agentcode.context.RepoMapRankHint("",
                conversation == null || conversation.editTracker == null ? java.util.List.of() : conversation.editTracker.paths());
        return promptAssembler.assemble(workspace, permissionSummary, snapshot, hint);
    }

    private void bindStrategy(Conversation conversation) {
        if (conversation == null) return;
        conversation.strategy = SessionStrategyState.load(
                new SessionStrategyStore(sessions.sessionDirectory()), conversation.id);
        conversation.experience = new ExperienceRecorder(
                conversation.id, new ExperienceChainStore(sessions.sessionDirectory()));
        conversation.editTracker = com.agentcode.tool.SessionEditTracker.load(
                sessions.sessionDirectory(), conversation.id);
        conversation.evidenceLedger = com.agentcode.session.EvidenceLedger.load(
                sessions.sessionDirectory(), conversation.id, conversation.executionCwd);
    }

    private void trace(HttpExchange exchange, String id) throws IOException {
        Conversation c = conversation(id);
        ObjectNode out = MAPPER.createObjectNode().put("sessionId", id);
        ArrayNode events = out.putArray("events");
        if (c != null) {
            synchronized (c) {
                for (JsonNode event : c.trace) events.add(event);
            }
        }
        byte[] bytes = (out.toPrettyString() + "\n").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"agentcode-trace-" + id + ".json\"");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream outStream = exchange.getResponseBody()) {
            outStream.write(bytes);
        }
    }

    private void events(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        subscribers.put(out, new Object());
        clientEpoch.incrementAndGet();
        try {
            out.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            while (true) {
                Thread.sleep(4000);
                out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (Exception ignored) {
        } finally {
            subscribers.remove(out);
            try {
                out.close();
            } catch (Exception ignored) {
            }
            clientDisconnected();
        }
    }

    private void publish(String type, String sessionId, JsonNode payload) {
        publish(type, sessionId, payload, null);
    }

    /** {@code livePayload} 只发给在线订阅者，不进入轨迹和评估文件。 */
    private void publish(String type, String sessionId, JsonNode payload, JsonNode livePayload) {
        ObjectNode e = MAPPER.createObjectNode().put("eventId", UUID.randomUUID().toString()).put("time", Instant.now().toString()).put("type", type).put("sessionId", sessionId).set("payload", payload);
        Conversation c = conversation(sessionId);
        if (c != null) {
            synchronized (c) {
                c.trace.add(e.deepCopy());
            }
        }
        persistEvaluationEvent(e);
        if (livePayload != null) e.set("payload", livePayload);
        byte[] bytes = ("event: agent_event\ndata: " + e.toString() + "\n\n").getBytes(StandardCharsets.UTF_8);
        for (OutputStream out : subscribers.keySet()) {
            try {
                synchronized (out) {
                    out.write(bytes);
                    out.flush();
                }
            } catch (Exception ex) {
                subscribers.remove(out);
            }
        }
    }

    private void broadcast(String type, JsonNode payload) {
        ObjectNode e = MAPPER.createObjectNode().put("eventId", UUID.randomUUID().toString()).put("time", Instant.now().toString()).put("type", type).put("sessionId", "").set("payload", payload);
        byte[] bytes = ("event: agent_event\ndata: " + e.toString() + "\n\n").getBytes(StandardCharsets.UTF_8);
        for (OutputStream out : subscribers.keySet()) {
            try {
                synchronized (out) {
                    out.write(bytes);
                    out.flush();
                }
            } catch (Exception ex) {
                subscribers.remove(out);
            }
        }
    }

    private Path evaluationPath(String sessionId) {
        return cwd.resolve(".agentcode").resolve("evaluation").resolve("sessions").resolve(sessionId + ".jsonl");
    }

    private List<JsonNode> loadEvaluationTrace(String sessionId) {
        Path file = evaluationPath(sessionId);
        if (!Files.isRegularFile(file)) return List.of();
        try {
            List<JsonNode> result = new ArrayList<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
                if (!line.isBlank()) result.add(MAPPER.readTree(line));
            return result;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private void persistEvaluationEvent(JsonNode event) {
        try {
            Path file = evaluationPath(event.path("sessionId").asText());
            Files.createDirectories(file.getParent());
            Files.writeString(file, event.toString() + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    private static String errorMessage(Throwable error) {
        if (error == null) return "未知错误";
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }

    private static String truncate(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "\n…[truncated]";
    }

    private static int positive(JsonNode body, String field, int fallback) {
        int value = body.path(field).asInt(fallback);
        if (value <= 0) throw new IllegalArgumentException(field + " must be positive");
        return value;
    }

    private static int nonNegative(JsonNode body, String field, int fallback) {
        int value = body.path(field).asInt(fallback);
        if (value < 0) throw new IllegalArgumentException(field + " must be non-negative");
        return value;
    }

    private static String authHint(String token) {
        if (token == null || token.isBlank()) return "";
        return token.length() <= 4 ? "••••" : "••••" + token.substring(token.length() - 4);
    }

    private static String queryParameter(String rawQuery, String name) {
        if (rawQuery == null) return "";
        for (String pair : rawQuery.split("&")) {
            String[] parts = pair.split("=", 2);
            String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            if (name.equals(key)) return parts.length == 1 ? "" : URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
        }
        return "";
    }

    private static String titleFor(String content) {
        String oneLine = content.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 28 ? oneLine : oneLine.substring(0, 28) + "…";
    }

    private static ObjectNode ok(String message, String id) {
        return MAPPER.createObjectNode().put("ok", true).put("message", message).put("sessionId", id);
    }

    private static void resource(HttpExchange e, String name, String type) throws IOException {
        var in = AgentCodeWebServer.class.getClassLoader().getResourceAsStream(name);
        if (in == null) {
            error(e, 404, "resource not found");
            return;
        }
        byte[] b = in.readAllBytes();
        e.getResponseHeaders().set("Content-Type", type);
        e.getResponseHeaders().set("Cache-Control", "no-store");
        e.sendResponseHeaders(200, b.length);
        try (OutputStream o = e.getResponseBody()) {
            o.write(b);
        }
    }

    private static void json(HttpExchange e, JsonNode n) throws IOException {
        byte[] b = n.toString().getBytes(StandardCharsets.UTF_8);
        e.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        e.sendResponseHeaders(200, b.length);
        try (OutputStream o = e.getResponseBody()) {
            o.write(b);
        }
    }

    private static void error(HttpExchange e, int status, String message) throws IOException {
        ObjectNode n = MAPPER.createObjectNode().put("ok", false).put("error", message == null ? "error" : message);
        byte[] b = n.toString().getBytes(StandardCharsets.UTF_8);
        e.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        e.sendResponseHeaders(status, b.length);
        try (OutputStream o = e.getResponseBody()) {
            o.write(b);
        }
    }

    @Override
    public synchronized void close() {
        if (server != null) server.stop(0);
        permissionBroker.close();
        reviewBroker.close();
        planConfirmBroker.close();
        deliveryConfirmBroker.close();
        secretReadBroker.close();
        commandApprovalBroker.close();
        turns.shutdownNow();
        scheduler.shutdownNow();
        for (OutputStream o : subscribers.keySet()) {
            try {
                o.close();
            } catch (Exception ignored) {
            }
        }
        subscribers.clear();
    }

    private final class Conversation {
        final String id;
        final ModeController mode = new ModeController();
        final SessionNetworkGrants networkGrants = new SessionNetworkGrants();
        final TestRunStore testRunStore = new TestRunStore();
        String title = "会话";
        String parentSessionId;
        Integer forkBoundary;
        Path executionCwd = cwd;
        Path worktreePath;
        String gitBranch;
        String baseCommit;
        String awaitingUserQuestion;
        List<ChatMessage> messages = new ArrayList<>();
        List<JsonNode> trace = new ArrayList<>();
        int savedCount = 1, turns, toolCalls, errors, compactions, contextTokens;
        boolean running, titleLocked, worktreeUnavailable, cancelRequested;
        volatile AgentLoop runningAgentLoop;
        Instant updatedAt = Instant.now();
        SessionStrategyState strategy;
        ExperienceRecorder experience;
        com.agentcode.tool.SessionEditTracker editTracker;
        com.agentcode.session.EvidenceLedger evidenceLedger;
        final com.agentcode.config.EffortFallbackState effortFallback = new com.agentcode.config.EffortFallbackState();
        com.agentcode.delivery.DeliveryController delivery;

        Conversation(String id) {
            this.id = id;
        }
    }
}
