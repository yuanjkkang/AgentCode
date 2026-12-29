package com.agentcode.tui;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentcode.command.SlashCommand;
import com.agentcode.config.ConfigLoader;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.CompactService;
import com.agentcode.reflection.ExperienceChainStore;
import com.agentcode.reflection.ExperienceRecorder;
import com.agentcode.reflection.ReflectionService;
import com.agentcode.context.ContextStats;
import com.agentcode.context.TokenEstimator;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.ChatMessage;
import com.agentcode.context.RepoMapService;
import com.agentcode.evaluation.SessionStrategyState;
import com.agentcode.evaluation.SessionStrategyStore;
import com.agentcode.evaluation.StrategySnapshot;
import com.agentcode.instructions.InstructionLoader;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.command.ModeCommands;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.McpService;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeChangeResult;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmRequest;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.ModelAdapterFactory;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalRequest;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.permissions.PermissionPrompt;
import com.agentcode.permissions.PermissionRequest;
import com.agentcode.permissions.PermissionResponse;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadRequest;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.session.SessionStore;
import com.agentcode.session.SessionWorkspace;
import com.agentcode.skills.SkillService;
import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewRequest;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

/**
 * 全屏终端界面。负责采集按键、维护会话状态，并把渲染交给 {@link TuiRenderer}。
 *
 * <p>事件循环跑在主线程：读终端字节、分流到审批层或输入框。模型回合、压缩和会阻塞的
 * 快捷工具跑在工作线程，避免卡住按键。权限、Diff、计划确认等提示通过
 * {@code CompletableFuture} 把工作线程挂起，等事件循环收到按键后再完成。
 *
 * <p>本类不实现工具算法，也不直接改 Git 内部状态。斜杠命令由 {@link TuiCommands} 分发。
 */
public class TuiApp {

    /**
     * 权限、审查、计划确认等阻塞提示的最长等待秒数。超时按拒绝处理。
     */
    private static final int PERMISSION_TIMEOUT_SECS = 120;

    /**
     * PageUp / PageDown 一次滚动的行数。
     */
    static final int SCROLL_STEP = 5;
    /**
     * 斜杠补全菜单最多显示的行数。
     */
    static final int SLASH_MENU_MAX_ROWS = 7;
    /**
     * 忙碌时状态区最多展示的进度行数。
     */
    static final int LIVE_PROGRESS_MAX_LINES = 5;

    /**
     * 忙碌指示动画帧。光标闪烁线程每 500ms 切一帧。
     */
    static final String[] SPINNER_FRAMES = {"|", "/", "-", "\\"};

    private final ToolRegistry tools;
    /**
     * 当前模型适配器。/model 切换后会替换，并重建 AgentLoop。
     */
    private ModelAdapter model;
    /**
     * 启动时的项目根目录。恢复会话时用它解析 worktree，不随当前执行目录漂移。
     */
    private final Path projectCwd;
    /**
     * 当前实际执行目录。恢复绑定了 worktree 的会话后会切到该 worktree。
     */
    private Path cwd;
    private final int maxSteps;
    private RuntimeConfig config;
    /** 启动参数 {@code --mock}。为 true 时显示名和适配器都保持 Mock。 */
    private boolean mockFlag;
    private final GitCheckpointService checkpointService;
    private final SystemPromptAssembler promptAssembler;
    private final RepoMapService repoMapService;
    private com.agentcode.context.SymbolIndexService symbolIndexService;
    private final SessionMcpCatalog mcpCatalog;
    private com.agentcode.delivery.DeliveryController delivery;
    private com.agentcode.model.RoleModelRegistry roleModels;
    private com.agentcode.context.ProjectMapService projectMapService;

    private Terminal terminal;
    private Writer writer;
    private AgentLoop loop;
    private SessionStore sessions;
    private PermissionManager permissions;
    /**
     * 当前会话模式。工作线程跑一轮时由 beginTurn / endTurn 保护。
     */
    private final ModeController mode = new ModeController();
    private AgentMode startupMode;
    /**
     * 本会话已允许的网络主机。新会话、恢复或分叉时必须重建，不得跨会话继承。
     */
    private SessionNetworkGrants networkGrants = new SessionNetworkGrants();
    /**
     * 启动时的模式提示只显示一次。
     */
    private boolean modeHintShown;
    /**
     * 交给模型的完整消息列表，含系统提示。
     */
    private final List<ChatMessage> messages = new ArrayList<>();
    private String sessionId;
    /**
     * 已经写入会话文件的消息条数。后续保存只追加新增部分。
     */
    private int savedCount;

    /**
     * 界面上展示的会话记录。工作线程也会写入，读写必须加锁。
     */
    private final List<TranscriptEntry> transcript = new ArrayList<>();
    int nextEntryId = 1;

    /**
     * 斜杠补全菜单当前高亮下标。
     */
    int slashMenuSelectedIndex;
    volatile SessionPickerState sessionPicker;
    /**
     * 权限提示里选了“拒绝并反馈”后，输入框改为收集拒绝原因。
     */
    volatile boolean approvalFeedbackMode;
    final StringBuilder approvalFeedbackInput = new StringBuilder();
    /**
     * 压缩完成后短暂显示在状态区的提示，例如节省了多少 token。
     */
    String compactNotification;
    SessionStrategyState strategy;
    com.agentcode.tool.SessionEditTracker editTracker;
    com.agentcode.session.EvidenceLedger evidenceLedger;
    private com.agentcode.evaluation.TurnMetricsRecorder turnMetrics;
    private com.agentcode.config.EffortFallbackState effortFallback = new com.agentcode.config.EffortFallbackState();

    String effortName() {
        return config == null ? "default" : config.reasoningEffort().protocolValue();
    }

    String recentMetrics() {
        String line = turnMetrics == null ? "" : turnMetrics.statusLine();
        return line.isEmpty() ? "" : "\n" + line;
    }
    ExperienceRecorder experience;
    /**
     * 输入历史文件，位于用户主目录下的 history.jsonl。
     */
    private Path historyFile;
    /**
     * 当前输入框文本。
     */
    String input = "";
    /**
     * 输入框光标位置，按 Java 字符下标计。
     */
    int cursorPos;
    /**
     * 模型回合、压缩或快捷工具正在执行。忙碌时普通输入被忽略。
     */
    volatile boolean isBusy;
    volatile long busyStartedAtMillis;
    volatile CompletableFuture<?> agentFuture;
    String statusText;
    int turnToolCalls;
    final Deque<ToolStatus> recentTools = new ArrayDeque<>();
    final TestRunStore testRunStore = new TestRunStore();
    String runningToolName;
    private ContextStats contextStats;
    private final List<String> history = new ArrayList<>();
    /**
     * 当前翻到的历史下标。等于 history.size() 表示停在正在编辑的草稿上。
     */
    private int historyIndex;
    /**
     * 翻历史前正在编辑的草稿。翻到最新一条之后恢复。
     */
    private String historyDraft = "";
    /**
     * 非空表示工作线程正在等权限确认，事件循环必须把按键交给审批层。
     */
    volatile PendingApproval pendingApproval;
    volatile PendingReview pendingReview;
    volatile PendingPlanConfirm pendingPlanConfirm;
    volatile PendingDeliveryConfirm pendingDeliveryConfirm;
    volatile PendingSecretRead pendingSecretRead;
    volatile PendingCommandApproval pendingCommandApproval;
    /**
     * Diff 审查里选了反馈后，输入框改为收集拒绝原因。
     */
    volatile boolean reviewFeedbackMode;
    final StringBuilder reviewFeedbackInput = new StringBuilder();
    /**
     * 事件循环是否继续。Ctrl+C 空闲退出、/exit、输入流结束都会置为 false。
     */
    volatile boolean running = true;
    /**
     * 正在流式写入的助手条目 id。完成后置空。
     */
    Integer streamingAssistantEntryId;
    /**
     * 当前流式助手消息的累积文本。完成后清空。
     */
    final StringBuilder streamingAssistantBuffer = new StringBuilder();
    /**
     * 本轮工具进度行。监听器和工作线程都会改，必须加锁。
     */
    final List<String> turnProgressTrace = new ArrayList<>();
    /**
     * 本轮进度块在会话记录中的条目 id。回合结束后可继续展开查看。
     */
    Integer progressTraceEntryId;
    final Set<Integer> expandedProgressEntries = new HashSet<>();
    volatile boolean showProgressDetails;
    volatile boolean cursorBlinkVisible = true;
    private ScheduledExecutorService cursorBlinker;

    /**
     * 会话记录向上滚动的行数。0 表示贴着底部。
     */
    int transcriptScrollOffset;
    /**
     * 为 true 时新内容到达后自动滚到底部。用户向上翻看后关闭。
     */
    boolean transcriptAutoScroll = true;

    volatile String statusLineText = "";
    volatile int spinnerFrame;
    /**
     * 模型思考增量。助手正文开始输出后清空。
     */
    volatile String thinkingText;

    /**
     * 启动时发现的技能数量。-1 表示尚未统计。
     */
    int skillCount = -1;
    /**
     * 启动时发现的 MCP 工具数量。-1 表示尚未统计。
     */
    int mcpToolCount = -1;

    /**
     * 上次渲染时的终端尺寸。-1 表示尚未记录。
     */
    int lastTermWidth = -1;
    int lastTermHeight = -1;

    /**
     * 会话记录渲染缓存。{@code transcriptDirty} 为 false 时可复用。
     */
    List<String> cachedRenderLines;
    /**
     * 会话记录有变更时为 true，渲染后由 TuiRenderer 清掉。
     */
    boolean transcriptDirty = true;

    // --- 委托 ---
    /**
     * 实际绘制终端画面。TuiApp 只提供状态。
     */
    private TuiRenderer renderer;

    // --- 记录类型 ---

    /**
     * 最近执行过的工具及其成败，供状态区展示。
     */
    record ToolStatus(String name, boolean isError) {
    }

    /**
     * 工作线程正在等待的权限确认。{@code selectedIndex} 是方向键当前高亮项。
     */
    record PendingApproval(PermissionRequest request, CompletableFuture<PermissionResponse> future,
                           int selectedIndex) {
    }

    /**
     * 工作线程正在等待的文件 Diff 审查。
     */
    record PendingReview(FileReviewRequest request, CompletableFuture<FileReviewDecision> future) {
    }

    /**
     * 工作线程正在等待的计划确认。
     */
    record PendingPlanConfirm(PlanConfirmRequest request, CompletableFuture<PlanConfirmDecision> future) {
    }

    record PendingDeliveryConfirm(com.agentcode.delivery.DeliveryConfirmRequest request,
            CompletableFuture<com.agentcode.delivery.DeliveryConfirmDecision> future) {
    }

    /**
     * 工作线程正在等待的敏感文件读取确认。
     */
    record PendingSecretRead(SecretReadRequest request, CompletableFuture<SecretReadDecision> future) {
    }

    /**
     * 工作线程正在等待的命令审批，含网络主机和外部路径。
     */
    record PendingCommandApproval(CommandApprovalRequest request, CompletableFuture<CommandApprovalDecision> future) {
    }

    /**
     * 会话选择器状态。
     * {@code deleteConfirmIndex} 为 -1 表示尚未进入删除确认；
     * {@code allProjects} 为 true 时先浏览项目，再进入该项目的会话列表；
     * {@code browseStorageName} 非空表示当前列表来自其他项目。
     */
    record SessionPickerState(
            List<SessionStore.SessionSummary> sessions,
            int selectedIndex,
            int deleteConfirmIndex,
            boolean allProjects,
            List<SessionStore.ProjectMeta> projects,
            int projectIndex,
            String browseStorageName
    ) {
    }

    // --- 供 TuiRenderer 和 TuiCommands 使用的访问方法 ---
    // 这些方法只暴露当前界面状态，不在渲染层改业务规则。

    ToolRegistry tools() {
        return tools;
    }

    String modelName() {
        return com.agentcode.config.ModelDisplay.modelName(config, mockFlag);
    }

    String protocolName() {
        return com.agentcode.config.ModelDisplay.protocolName(config, mockFlag);
    }

    /** 启动参数 {@code --mock}。切换模型后仍强制走 Mock。 */
    public void applyMockFlag(boolean mockFlag) {
        this.mockFlag = mockFlag;
    }

    Path cwd() {
        return cwd;
    }

    SessionStore sessions() {
        return sessions;
    }

    PermissionManager permissions() {
        return permissions;
    }

    ModeController mode() {
        return mode;
    }

    String modeLabel() {
        return mode.current().label();
    }

    String sandboxLabel() {
        return com.agentcode.sandbox.SandboxLabels.current();
    }

    List<ChatMessage> messages() {
        return messages;
    }

    String sessionId() {
        return sessionId;
    }

    ContextStats contextStats() {
        return contextStats;
    }

    int skillCount() {
        return skillCount;
    }

    int mcpToolCount() {
        if (mcpCatalog != null) return mcpCatalog.toolsFor(cwd).size();
        return mcpToolCount;
    }

    int messageCount() {
        return messages.size();
    }

    SessionMcpCatalog mcpCatalog() {
        return mcpCatalog;
    }

    int toolCount() {
        int count = tools.list().size();
        if (mcpCatalog != null) count += mcpCatalog.toolsFor(cwd).size();
        return count;
    }

    boolean isBusy() {
        return isBusy;
    }

    int spinnerFrame() {
        return spinnerFrame;
    }

    String statusText() {
        return statusText;
    }

    String thinkingText() {
        return thinkingText;
    }

    String inputText() {
        return input;
    }

    int cursorPos() {
        return cursorPos;
    }

    boolean cursorBlinkVisible() {
        return cursorBlinkVisible;
    }

    boolean transcriptAutoScroll() {
        return transcriptAutoScroll;
    }

    int transcriptScrollOffset() {
        return transcriptScrollOffset;
    }

    Integer progressTraceEntryId() {
        return progressTraceEntryId;
    }

    boolean showProgressDetails() {
        return showProgressDetails;
    }

    boolean approvalFeedbackMode() {
        return approvalFeedbackMode;
    }

    String approvalFeedbackText() {
        return approvalFeedbackInput.toString();
    }

    PendingApproval pendingApproval() {
        return pendingApproval;
    }

    PendingReview pendingReview() {
        return pendingReview;
    }

    PendingPlanConfirm pendingPlanConfirm() {
        return pendingPlanConfirm;
    }

    PendingDeliveryConfirm pendingDeliveryConfirm() {
        return pendingDeliveryConfirm;
    }

    com.agentcode.delivery.DeliveryController delivery() {
        return delivery;
    }

    com.agentcode.model.RoleModelRegistry roleModels() {
        if (roleModels == null) {
            roleModels = new com.agentcode.model.RoleModelRegistry(config, tools, mockFlag, model);
        }
        return roleModels;
    }

    PendingSecretRead pendingSecretRead() {
        return pendingSecretRead;
    }

    PendingCommandApproval pendingCommandApproval() {
        return pendingCommandApproval;
    }

    boolean reviewFeedbackMode() {
        return reviewFeedbackMode;
    }

    String reviewFeedbackText() {
        return reviewFeedbackInput.toString();
    }

    /**
     * 组装本轮工具上下文。每次调用都会重新加载路径规则，
     * 并注入 TUI 自己的文件审查和敏感读取提示。
     */
    ToolContext toolContext() {
        PathRuleService.defaultFor(cwd).reload(cwd);
        return new ToolContext(cwd, permissions)
                .withFileReviewPrompt(new TuiFileReviewPrompt(this))
                .withModeController(mode)
                .withPathRuleService(PathRuleService.defaultFor(cwd))
                .withSecretReadPrompt(new TuiSecretReadPrompt(this))
                .withTestRunStore(testRunStore)
                .withSupportsImages(model.supportsImages())
                .withDeliveryController(ensureDelivery());
    }

    SessionPickerState sessionPicker() {
        return sessionPicker;
    }

    String compactNotification() {
        return compactNotification;
    }

    boolean hasPinnedProgress() {
        return progressTraceEntryId != null && !turnProgressTrace.isEmpty();
    }

    boolean isTranscriptDirty() {
        return transcriptDirty;
    }

    List<String> cachedRenderLines() {
        return cachedRenderLines;
    }

    int slashMenuSelectedIndex() {
        return slashMenuSelectedIndex;
    }

    boolean expandedProgressContains(int id) {
        return expandedProgressEntries.contains(id);
    }

    /**
     * 给渲染层一份进度行快照。空轨迹返回 null，避免画出空进度块。
     */
    String turnProgressTraceSnapshot() {
        synchronized (turnProgressTrace) {
            if (turnProgressTrace.isEmpty()) return null;
            return String.join("\n", new ArrayList<>(turnProgressTrace));
        }
    }

    int nextEntryId() {
        return nextEntryId++;
    }

    /**
     * /exit 等命令通过这里结束事件循环。
     */
    void setRunning(boolean v) {
        running = v;
    }

    void setTranscriptScrollOffset(int v) {
        transcriptScrollOffset = v;
    }

    void setTranscriptAutoScroll(boolean v) {
        transcriptAutoScroll = v;
    }

    void setCachedRenderLines(List<String> lines) {
        cachedRenderLines = lines;
    }

    void setTranscriptDirty(boolean v) {
        transcriptDirty = v;
    }

    /**
     * 记录最近工具结果，最多保留 10 条。
     */
    void addRecentTool(String name, boolean isError) {
        recentTools.addLast(new ToolStatus(name, isError));
        if (recentTools.size() > 10) recentTools.removeFirst();
    }

    /**
     * 在工作线程执行快捷工具。权限和 Diff 审查会阻塞等待按键，
     * 不能占用事件循环，否则审查层收不到输入。
     */
    void runShortcutTool(String toolName, JsonNode input) {
        addEntry(new TranscriptEntry.Tool(nextEntryId(), toolName, TranscriptEntry.ToolStatus.RUNNING, input.toString()));
        isBusy = true;
        busyStartedAtMillis = System.currentTimeMillis();
        statusText = "正在执行 " + toolName;
        statusLineText = statusText;
        render();
        CompletableFuture.runAsync(() -> {
            try {
                var result = tools.execute(toolName, input, toolContext());
                addRecentTool(toolName, !result.ok());
                addEntry(new TranscriptEntry.Tool(nextEntryId(), toolName,
                        result.ok() ? TranscriptEntry.ToolStatus.SUCCESS : TranscriptEntry.ToolStatus.ERROR,
                        result.output() == null ? "" : result.output()));
            } catch (Exception error) {
                addEntry(new TranscriptEntry.Tool(nextEntryId(), toolName,
                        TranscriptEntry.ToolStatus.ERROR, error.getMessage() == null ? error.toString() : error.getMessage()));
            } finally {
                isBusy = false;
                busyStartedAtMillis = 0;
                statusText = null;
                statusLineText = "";
                render();
            }
        });
    }

    /**
     * 忙碌超过 3 秒后，在状态文案后附上已用时间。
     */
    String statusWithElapsed() {
        if (!isBusy || busyStartedAtMillis <= 0) return statusText;
        long elapsed = Math.max(0, System.currentTimeMillis() - busyStartedAtMillis);
        long seconds = elapsed / 1000;
        String action = statusText == null ? "正在等待模型" : statusText;
        String withCount = action + " · 工具 " + turnToolCalls;
        if (seconds < 3) return withCount;
        return withCount + " (" + formatElapsed(seconds) + ")";
    }

    /**
     * 把秒数格式化成 12s 或 1m 5s。
     */
    private static String formatElapsed(long seconds) {
        long minutes = seconds / 60;
        long rest = seconds % 60;
        return minutes > 0 ? minutes + "m " + rest + "s" : rest + "s";
    }

    // --- 公共接口 ---

    public TuiApp(ToolRegistry tools, ModelAdapter model, Path cwd, int maxSteps,
                  RuntimeConfig config) {
        this(tools, model, cwd, maxSteps, config, new GitCheckpointService());
    }

    /**
     * {@code cwd} 会先走 CanonicalPath，避免 /var 与 /private/var 被当成两个工作区。
     */
    public TuiApp(ToolRegistry tools, ModelAdapter model, Path cwd, int maxSteps,
                  RuntimeConfig config, GitCheckpointService checkpointService) {
        this(tools, model, cwd, maxSteps, config, checkpointService, null, null, null);
    }

    /** 生产构造收下组装器、摘要服务和 MCP 目录，切换工作区后重建循环时继续注入。 */
    public TuiApp(ToolRegistry tools, ModelAdapter model, Path cwd, int maxSteps,
                  RuntimeConfig config, GitCheckpointService checkpointService,
                  SystemPromptAssembler promptAssembler, RepoMapService repoMapService) {
        this(tools, model, cwd, maxSteps, config, checkpointService, promptAssembler, repoMapService, null);
    }

    public TuiApp(ToolRegistry tools, ModelAdapter model, Path cwd, int maxSteps,
                  RuntimeConfig config, GitCheckpointService checkpointService,
                  SystemPromptAssembler promptAssembler, RepoMapService repoMapService,
                  SessionMcpCatalog mcpCatalog) {
        this.tools = tools;
        this.model = model;
        this.projectCwd = CanonicalPath.resolve(cwd);
        this.cwd = this.projectCwd;
        this.maxSteps = maxSteps;
        this.config = config;
        this.checkpointService = checkpointService == null ? new GitCheckpointService() : checkpointService;
        this.promptAssembler = promptAssembler;
        this.repoMapService = repoMapService;
        this.mcpCatalog = mcpCatalog;
    }

    /** 生产装配把共用符号情报交给循环，写文件后才能失效同一份缓存。 */
    public void applySymbolIndexService(com.agentcode.context.SymbolIndexService symbolIndexService) {
        this.symbolIndexService = symbolIndexService;
    }

    /** 启动参数里的 {@code --mode} 在界面打开后立刻生效，并写入当前会话。 */
    public void applyStartupMode(AgentMode mode) {
        this.startupMode = mode;
    }

    /**
     * 打开终端、进入全屏原始模式，然后进入事件循环。
     * 退出时无论成功失败都恢复终端，避免光标和鼠标模式残留。
     */
    public void run() {
        try {
            terminal = TerminalBuilder.builder()
                    .system(true)
                    .build();
            writer = terminal.writer();

            renderer = new TuiRenderer(terminal, writer, config.contextWindow());

            configureExecutionWorkspace(projectCwd);
            sessions = new SessionStore(projectCwd);
            sessionId = UUID.randomUUID().toString().substring(0, 8);
            restoreDelivery();
            bindStrategyForCurrentSession();
            // 系统提示算作已保存的第一条，后续只追加用户和助手消息。
            savedCount = 1;
            messages.add(new ChatMessage.SystemMessage(systemPrompt()));
            if (startupMode != null) {
                mode.switchIdle(startupMode);
                persistMode();
            }
            if (!modeHintShown) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, ModeCommands.firstHint(mode)));
                modeHintShown = true;
            }
            historyFile = RuntimeConfig.homeDir().resolve("history.jsonl");
            try {
                if (java.nio.file.Files.exists(historyFile)) {
                    var lines = java.nio.file.Files.readAllLines(historyFile, java.nio.charset.StandardCharsets.UTF_8);
                    for (var line : lines) {
                        if (!line.isBlank()) history.add(line.trim());
                    }
                }
            } catch (Exception ignored) {
            }
            historyIndex = history.size();

            try {
                sessions.cleanupExpiredSessions(Duration.ofDays(30));
            } catch (Exception ignored) {
            }

            try {
                var summaries = sessions.list();
                if (!summaries.isEmpty()) {
                    addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                            "Found " + summaries.size() + " saved session(s). Type /resume to continue one."));
                }
            } catch (Exception ignored) {
            }

            try {
                skillCount = new SkillService(cwd).discover().size();
            } catch (Exception ignored) {
            }
            try {
                // 生产路径由会话目录按需提供 MCP 工具，启动时不再同步连接全部服务器。
                if (mcpCatalog == null) {
                    var store = new ManagementStore();
                    mcpToolCount = new McpService(store, cwd).listTools().size();
                }
            } catch (Exception ignored) {
            }

            // 原始模式按字节读键；备用屏幕避免污染用户原来的终端内容。
            terminal.enterRawMode();
            writer.write(Ansi.ENTER_ALT);
            writer.write(Ansi.HIDE_CURSOR);
            writer.write(Ansi.ENABLE_SGR_MOUSE);
            writer.flush();

            // Ctrl+C 在忙碌时取消本轮，空闲时退出界面。
            terminal.handle(Terminal.Signal.INT, signal -> {
                if (isBusy) {
                    cancelAgent();
                } else {
                    running = false;
                }
            });
            terminal.handle(Terminal.Signal.WINCH, signal -> handleResize());
            handleResize();
            startCursorBlinker();
            render();
            eventLoop();

        } catch (Exception e) {
            System.err.println("TUI error: " + e.getMessage());
            e.printStackTrace();
        } finally {
            cleanup();
        }
    }

    /**
     * 退出全屏、恢复光标和鼠标模式，并提示如何恢复本次会话。
     */
    private void cleanup() {
        try {
            if (cursorBlinker != null) {
                cursorBlinker.shutdownNow();
                cursorBlinker = null;
            }
            writer.write(Ansi.SHOW_CURSOR);
            writer.write(Ansi.DISABLE_SGR_MOUSE);
            writer.write(Ansi.EXIT_ALT);
            writer.write("\nSession " + sessionId + " saved. To resume: agentcode --resume " + sessionId + "\n");
            writer.flush();
            if (terminal != null) terminal.close();
        } catch (Exception ignored) {
        }
    }

    // --- 会话记录辅助 ---
    // transcript 会被事件循环和工作线程同时读写，所有访问都要加锁。

    /**
     * 追加一条会话记录，并标记需要重绘。
     */
    void addEntry(TranscriptEntry entry) {
        synchronized (transcript) {
            transcript.add(entry);
        }
        transcriptDirty = true;
    }

    /**
     * 替换指定下标的会话记录。
     */
    private void setEntry(int index, TranscriptEntry entry) {
        synchronized (transcript) {
            transcript.set(index, entry);
        }
        transcriptDirty = true;
    }

    /**
     * 清空界面会话记录。恢复或新建会话时使用。
     */
    void clearEntries() {
        synchronized (transcript) {
            transcript.clear();
        }
        transcriptDirty = true;
    }

    /**
     * 当前会话记录条数。
     */
    int transcriptSize() {
        synchronized (transcript) {
            return transcript.size();
        }
    }

    /**
     * 渲染时用快照，避免边画边被工作线程改列表。
     */
    List<TranscriptEntry> transcriptSnapshot() {
        synchronized (transcript) {
            return new ArrayList<>(transcript);
        }
    }

    // --- 光标闪烁 ---

    /**
     * 每 500ms 刷新一次。忙碌时转 spinner，空闲时闪输入光标。
     * 会话选择器和权限提示打开时不刷新，避免盖住当前交互。
     */
    private void startCursorBlinker() {
        cursorBlinker = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "agentcode-cursor-blink");
            thread.setDaemon(true);
            return thread;
        });
        cursorBlinker.scheduleAtFixedRate(() -> {
            if (!running || terminal == null || writer == null) return;
            if (sessionPicker != null || pendingApproval != null) return;
            if (isBusy) {
                spinnerFrame = (spinnerFrame + 1) % SPINNER_FRAMES.length;
                updateStatusLine();
                render();
            } else {
                cursorBlinkVisible = !cursorBlinkVisible;
                render();
            }
        }, 500, 500, TimeUnit.MILLISECONDS);
    }

    // --- 事件循环 ---

    /**
     * 主线程按键循环。{@code terminal.reader().read()} 返回的是原始字节，不是字符名：
     * 控制键是 0x00–0x1F，可打印字符从 0x20（空格）开始。
     *
     * <p>分流顺序固定：先把按键交给正在等待的审批层，再处理会话选择器，
     * 忙碌时只接受取消、展开进度和滚动，空闲时才进入输入框 switch。
     * 审批必须排在输入框前面，否则按键会被当成普通文字吃掉，工作线程会一直等。
     */
    private void eventLoop() throws IOException {
        while (running) {
            int c = terminal.reader().read();
            // 读到负数表示输入流结束，例如终端被关掉。
            if (c < 0) break;

            handleResize();

            // 工作线程正卡在权限确认上，按键只交给审批层。
            if (pendingApproval != null) {
                handleApprovalKey(c);
                continue;
            }

            // 工作线程正卡在文件 Diff 审查上。
            if (pendingReview != null) {
                handleReviewKey(c);
                continue;
            }

            // 工作线程正卡在计划确认上。
            if (pendingPlanConfirm != null) {
                handlePlanConfirmKey(c);
                continue;
            }

            if (pendingDeliveryConfirm != null) {
                handleDeliveryConfirmKey(c);
                continue;
            }

            // 工作线程正卡在敏感文件读取确认上。
            if (pendingSecretRead != null) {
                handleSecretReadKey(c);
                continue;
            }

            // 工作线程正卡在命令审批上，含网络主机和外部路径。
            if (pendingCommandApproval != null) {
                handleCommandApprovalKey(c);
                continue;
            }

            // 会话选择器打开时，按键只用于浏览、恢复或删除会话。
            if (sessionPicker != null) {
                handleSessionPickerKey(c);
                continue;
            }

            // 模型回合或快捷工具执行中：禁止改输入框，避免半截提交。
            if (isBusy) {
                // 0x03 = Ctrl+C：协作式取消当前轮。
                if (c == 0x03) {
                    cancelAgent();
                    continue;
                }
                // 0x0F = Ctrl+O：展开或收起本轮进度详情。
                if (c == 0x0F) {
                    toggleLastProgressExpanded();
                    continue;
                }
                // 0x1B = ESC：后面可能跟方向键、PageUp 或鼠标滚轮，用来翻看会话记录。
                if (c == 0x1B) {
                    compactNotification = null;
                    handleEscapeSequence(TuiInputParser.readEscapeSequence(c, terminal));
                }
                continue;
            }

            // 空闲输入框。下面的十六进制值是终端原始控制码。
            switch (c) {
                // 0x03 = Ctrl+C：空闲时退出 TUI。
                case 0x03 -> {
                    running = false;
                    return;
                }
                // 0x0D = CR，0x0A = LF。不同终端的回车可能发其中一个。
                // 斜杠菜单还没补全到完整用法时，回车先填入选中命令；已经是完整命令才提交。
                case 0x0D, 0x0A -> {
                    compactNotification = null;
                    var cmds = getVisibleCommands();
                    if (!cmds.isEmpty()) {
                        int idx = Math.min(slashMenuSelectedIndex, cmds.size() - 1);
                        if (!input.equals(cmds.get(idx).usage())) {
                            fillSlashCommand(cmds.get(idx));
                            break;
                        }
                    }
                    submitInput();
                }
                // 0x7F = DEL，0x08 = BS。多数终端 Backspace 发 0x7F，少数发 0x08。
                case 0x7F, 0x08 -> handleBackspace();
                // 0x09 = Tab：空输入时插入 "/" 打开命令菜单；菜单打开时补全当前选中项。
                case 0x09 -> handleTab();
                // 0x1B = ESC：单独按下是 Escape；后面还有字节时是方向键、功能键或鼠标序列。
                case 0x1B -> {
                    compactNotification = null;
                    handleEscapeSequence(TuiInputParser.readEscapeSequence(c, terminal));
                }
                // 0x15 = Ctrl+U：清空整行输入，光标回到开头。
                case 0x15 -> {
                    input = "";
                    cursorPos = 0;
                    render();
                }
                // 0x01 = Ctrl+A：输入框有内容时把光标移到行首；空输入时把会话记录滚到顶部。
                case 0x01 -> {
                    if (input.isEmpty()) {
                        scrollToTop();
                    } else {
                        cursorPos = 0;
                        render();
                    }
                }
                // 0x05 = Ctrl+E：输入框有内容时把光标移到行尾；空输入时滚回底部并恢复自动滚动。
                case 0x05 -> {
                    if (input.isEmpty()) {
                        scrollToBottom();
                    } else {
                        cursorPos = input.length();
                        render();
                    }
                }
                // 0x10 = Ctrl+P：上一条输入历史，和方向上键同类。
                case 0x10 -> {
                    historyUp();
                    render();
                }
                // 0x0E = Ctrl+N：下一条输入历史，和方向下键同类。
                case 0x0E -> {
                    historyDown();
                    render();
                }
                // 0x0F = Ctrl+O：展开或收起进度详情。
                case 0x0F -> toggleLastProgressExpanded();
                default -> {
                    // 0x20 及以上才是可打印字符。更小的未处理控制码直接丢掉，避免写入输入框。
                    if (c >= 0x20) {
                        compactNotification = null;
                        slashMenuSelectedIndex = 0;
                        insertText(String.valueOf(Character.toChars(c)));
                    }
                }
            }
        }
    }

    // --- 输入处理 ---

    /**
     * 删除光标前一个字符。光标在行尾时直接截掉最后一个字符。
     */
    private void handleBackspace() {
        if (cursorPos <= 0 || input.isEmpty()) return;
        if (cursorPos >= input.length()) {
            input = input.substring(0, input.length() - 1);
        } else {
            input = input.substring(0, cursorPos - 1) + input.substring(cursorPos);
        }
        cursorPos--;
        render();
    }

    /**
     * 终端尺寸变化后重绘。尺寸没变则跳过，避免无意义刷新。
     */
    void handleResize() {
        if (terminal == null) return;
        int cols = terminal.getSize().getColumns();
        int rows = terminal.getSize().getRows();
        if (cols == lastTermWidth && rows == lastTermHeight) return;
        lastTermWidth = cols;
        lastTermHeight = rows;
        render();
    }

    /**
     * 空输入时打开斜杠菜单；菜单已打开时把当前高亮命令填进输入框。
     */
    private void handleTab() {
        if (input.isEmpty()) {
            input = "/";
            cursorPos = 1;
        } else {
            var cmds = getVisibleCommands();
            if (!cmds.isEmpty()) {
                int idx = Math.max(0, Math.min(slashMenuSelectedIndex, cmds.size() - 1));
                fillSlashCommand(cmds.get(idx));
                return;
            }
        }
        render();
    }

    /**
     * 处理 ESC 开头的完整序列。
     * {@code \033[A} 是普通方向键，{@code \033OA} 是应用光标模式下的同一按键。
     */
    private void handleEscapeSequence(String seq) {
        // 上方向键：斜杠菜单打开时上移高亮，否则翻上一条输入历史。
        if (seq.equals("\033[A") || seq.equals("\033OA")) {
            var cmds = getVisibleCommands();
            if (!cmds.isEmpty()) {
                slashMenuSelectedIndex = Math.max(0, slashMenuSelectedIndex - 1);
                render();
            } else {
                historyUp();
                render();
            }
            // 下方向键：斜杠菜单打开时下移高亮，否则翻下一条输入历史。
        } else if (seq.equals("\033[B") || seq.equals("\033OB")) {
            var cmds = getVisibleCommands();
            if (!cmds.isEmpty()) {
                slashMenuSelectedIndex = Math.min(cmds.size() - 1, slashMenuSelectedIndex + 1);
                render();
            } else {
                historyDown();
                render();
            }
            // Shift+Tab：循环切换会话模式。
        } else if (seq.equals("\033[Z")) {
            cycleMode();
            // 右方向键：光标右移一格。
        } else if (seq.equals("\033[C") || seq.equals("\033OC")) {
            if (cursorPos < input.length()) {
                cursorPos++;
                render();
            }
            // 左方向键：光标左移一格。
        } else if (seq.equals("\033[D") || seq.equals("\033OD")) {
            if (cursorPos > 0) {
                cursorPos--;
                render();
            }
            // Home：光标移到行首。
        } else if (seq.equals("\033[H") || seq.equals("\033[1~")) {
            cursorPos = 0;
            render();
            // End：光标移到行尾。
        } else if (seq.equals("\033[F") || seq.equals("\033[4~")) {
            cursorPos = input.length();
            render();
            // Delete：删除光标所在字符。
        } else if (seq.equals("\033[3~")) {
            if (cursorPos < input.length()) {
                input = input.substring(0, cursorPos) + input.substring(cursorPos + 1);
                render();
            }
            // PageUp：会话记录向上滚一页。
        } else if (seq.equals("\033[5~")) {
            scrollTranscript(-SCROLL_STEP);
            // PageDown：会话记录向下滚一页。
        } else if (seq.equals("\033[6~")) {
            scrollTranscript(SCROLL_STEP);
            // Alt+上 或 Ctrl+上：会话记录向上滚一行。
        } else if (seq.equals("\033[1;3A") || seq.equals("\033[1;5A")) {
            scrollTranscript(-1);
            // Alt+下 或 Ctrl+下：会话记录向下滚一行。
        } else if (seq.equals("\033[1;3B") || seq.equals("\033[1;5B")) {
            scrollTranscript(1);
        } else {
            Integer scrollDelta = TuiInputParser.parseMouseScroll(seq);
            if (scrollDelta != null) {
                scrollTranscript(scrollDelta);
                // 单独的 Escape：清空当前输入。超时后没读到后续字节时，序列就是单独的 ESC。
            } else if (seq.equals("\033")) {
                if (!input.isEmpty()) {
                    input = "";
                    cursorPos = 0;
                    render();
                }
            }
        }
    }

    /**
     * 翻到上一条历史。第一次离开当前草稿时先把草稿存下来。
     */
    private void historyUp() {
        if (history.isEmpty() || historyIndex <= 0) return;
        if (historyIndex == history.size()) historyDraft = input;
        historyIndex--;
        input = history.get(historyIndex);
        cursorPos = input.length();
    }

    /**
     * 翻到下一条历史。翻过最后一条后恢复离开历史前的草稿。
     */
    private void historyDown() {
        if (historyIndex >= history.size()) return;
        historyIndex++;
        input = historyIndex == history.size() ? historyDraft : history.get(historyIndex);
        cursorPos = input.length();
    }

    /**
     * 负数向上滚，并关闭自动滚到底部；正数向下滚。
     */
    private void scrollTranscript(int delta) {
        if (delta < 0) {
            transcriptAutoScroll = false;
        }
        transcriptScrollOffset = Math.max(0, transcriptScrollOffset + delta);
        render();
    }

    /**
     * 滚到会话记录顶部，并关闭自动滚动。
     */
    private void scrollToTop() {
        transcriptAutoScroll = false;
        transcriptScrollOffset = 0;
        render();
    }

    /**
     * 滚回底部，并重新打开自动滚动。
     */
    private void scrollToBottom() {
        transcriptAutoScroll = true;
        render();
    }

    /**
     * 在光标处插入文本。光标已在末尾时直接追加。
     */
    private void insertText(String text) {
        if (cursorPos >= input.length()) {
            input += text;
        } else {
            input = input.substring(0, cursorPos) + text + input.substring(cursorPos);
        }
        cursorPos += text.length();
        render();
    }

    // --- 斜杠菜单 ---

    /**
     * 输入以 "/" 开头时返回前缀匹配的命令。只输入 "/" 时列出全部。
     */
    List<SlashCommand> getVisibleCommands() {
        if (!input.startsWith("/")) return List.of();
        if (input.equals("/")) return TuiCommands.SLASH_COMMANDS;
        var matches = new ArrayList<SlashCommand>();
        for (var cmd : TuiCommands.SLASH_COMMANDS) {
            if (cmd.usage().startsWith(input)) {
                matches.add(cmd);
            }
        }
        return matches;
    }

    /**
     * 把选中命令的用法字符串填进输入框，光标放到末尾。
     */
    private void fillSlashCommand(SlashCommand cmd) {
        input = cmd.usage();
        cursorPos = input.length();
        slashMenuSelectedIndex = 0;
        render();
    }

    // --- 提交输入（斜杠命令分发） ---

    /**
     * 提交当前输入。先记入历史，再尝试斜杠命令；
     * 不是命令时交给 {@link AgentLoop} 在工作线程跑一轮。
     */
    private void submitInput() {
        var text = input.trim();
        if (text.isEmpty()) return;

        // 连续重复的同一条不重复写入历史。
        if (history.isEmpty() || !history.getLast().equals(text)) {
            history.add(text);
            if (historyFile != null) {
                try {
                    java.nio.file.Files.writeString(historyFile, text + "\n",
                            java.nio.charset.StandardCharsets.UTF_8,
                            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                } catch (Exception ignored) {
                }
            }
        }
        historyIndex = history.size();
        historyDraft = "";
        input = "";
        cursorPos = 0;

        addEntry(new TranscriptEntry.User(nextEntryId++, text));

        // 先尝试斜杠命令分发
        if (TuiCommands.execute(text, this)) {
            render();
            return;
        }

        // 提交给 AgentLoop。新一轮开始前必须先清掉上一轮取消标记。
        isBusy = true;
        busyStartedAtMillis = System.currentTimeMillis();
        progressTraceEntryId = null;
        showProgressDetails = false;
        thinkingText = null;
        synchronized (turnProgressTrace) {
            turnProgressTrace.clear();
        }
        turnToolCalls = 0;
        statusText = "正在等待模型";
        statusLineText = "正在等待模型";
        updateStatusLine();
        render();

        messages.add(new ChatMessage.UserMessage(text));
        if (strategy != null) {
            String turnNotice = strategy.noticeForUpcomingTurn().display();
            if (!turnNotice.isBlank()) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, turnNotice));
            }
        }
        loop.resetCancellation();

        agentFuture = CompletableFuture.runAsync(() -> {
            try {
                mode.beginTurn();
                PathRuleService.defaultFor(cwd).reload(cwd);
                var nextMessages = new ArrayList<>(loop.runTurn(messages));
                messages.clear();
                messages.addAll(nextMessages);
                sessions.save(sessionId, messages, savedCount);
                savedCount = messages.size();
                if (loop.isCancelled()) {
                    addEntry(new TranscriptEntry.Assistant(nextEntryId++, "(Interrupted)"));
                }
            } catch (Exception e) {
                if (loop.isCancelled()) {
                    appendInterruptedIfMissing();
                    addEntry(new TranscriptEntry.Assistant(nextEntryId++, "(Interrupted)"));
                    try {
                        sessions.save(sessionId, messages, savedCount);
                        savedCount = messages.size();
                    } catch (Exception ignored) {
                    }
                } else {
                    var failure = com.agentcode.core.TurnFailureText.from(
                            e, config == null ? null : config.authToken());
                    String failureText = failure.display();
                    messages.add(new ChatMessage.AssistantMessage(failureText));
                    addEntry(new TranscriptEntry.Assistant(nextEntryId++, failureText));
                    try {
                        sessions.save(sessionId, messages, savedCount);
                        savedCount = messages.size();
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                mode.endTurn();
                persistMode();
                clearStatusLine();
                isBusy = false;
                busyStartedAtMillis = 0;
                agentFuture = null;
                transcriptAutoScroll = true;
                statusText = null;
                contextStats = TokenEstimator.compute(messages, config.contextWindow());
                render();
            }
        });
    }

    /**
     * 取消当前轮。协作式取消只置位，不打断正在执行的工具线程。
     * 同时把所有挂起的审批按拒绝完成，否则工作线程会一直等按键。
     */
    private void cancelAgent() {
        // 协作式取消：只置位，不打断正在执行的工具线程。
        loop.cancel();
        denyPendingApproval();
        denyPendingReview();
        denyPendingPlanConfirm();
        denyPendingDeliveryConfirm();
        denyPendingSecretRead();
        denyPendingCommandApproval();
        streamingAssistantEntryId = null;
        streamingAssistantBuffer.setLength(0);
        thinkingText = null;
        progressTraceEntryId = null;
        showProgressDetails = false;
        synchronized (turnProgressTrace) {
            turnProgressTrace.clear();
        }
        runningToolName = null;
        recentTools.clear();
        clearStatusLine();
        statusText = "正在停止";
        statusLineText = "正在停止";
        render();
    }

    /**
     * 取消时把正在等待的权限确认视为拒绝，避免审批 future 一直阻塞工作线程。
     */
    private void denyPendingApproval() {
        var approval = pendingApproval;
        if (approval == null) return;
        pendingApproval = null;
        approvalFeedbackMode = false;
        approval.future().complete(new PermissionResponse(PermissionDecision.DENY_ONCE));
    }

    /**
     * 取消时拒绝正在等待的 Diff 审查，避免写入 future 一直阻塞。
     */
    private void denyPendingReview() {
        var review = pendingReview;
        if (review == null) return;
        pendingReview = null;
        reviewFeedbackMode = false;
        review.future().complete(FileReviewDecision.reject("用户停止了本轮"));
    }

    /**
     * 取消时把计划确认视为停止。
     */
    private void denyPendingPlanConfirm() {
        var pending = pendingPlanConfirm;
        if (pending == null) return;
        pendingPlanConfirm = null;
        pending.future().complete(new PlanConfirmDecision(PlanConfirmChoice.STOP));
    }

    /**
     * 在工作线程阻塞等待计划确认。超时按停止处理，失败关闭。
     * 按键由事件循环的 {@link #handlePlanConfirmKey} 送达。
     */
    PlanConfirmDecision askPlanConfirm(PlanConfirmRequest request) {
        var future = new CompletableFuture<PlanConfirmDecision>();
        pendingPlanConfirm = new PendingPlanConfirm(request, future);
        render();
        try {
            return future.get(PERMISSION_TIMEOUT_SECS, TimeUnit.SECONDS);
        } catch (Exception e) {
            return new PlanConfirmDecision(PlanConfirmChoice.STOP);
        } finally {
            pendingPlanConfirm = null;
        }
    }

    /**
     * 在工作线程阻塞等待敏感文件读取确认。超时或异常按拒绝处理。
     */
    SecretReadDecision askSecretRead(SecretReadRequest request) {
        var future = new CompletableFuture<SecretReadDecision>();
        pendingSecretRead = new PendingSecretRead(request, future);
        render();
        try {
            return future.get(PERMISSION_TIMEOUT_SECS, TimeUnit.SECONDS);
        } catch (Exception e) {
            return SecretReadDecision.deny();
        } finally {
            pendingSecretRead = null;
        }
    }

    /**
     * 取消时拒绝正在等待的敏感读取。
     */
    private void denyPendingSecretRead() {
        var pending = pendingSecretRead;
        if (pending == null) return;
        pendingSecretRead = null;
        pending.future().complete(SecretReadDecision.deny());
    }

    /**
     * 在工作线程阻塞等待命令审批。超时或异常按拒绝处理。
     */
    CommandApprovalDecision askCommandApproval(CommandApprovalRequest request) {
        var future = new CompletableFuture<CommandApprovalDecision>();
        pendingCommandApproval = new PendingCommandApproval(request, future);
        render();
        try {
            return future.get(PERMISSION_TIMEOUT_SECS, TimeUnit.SECONDS);
        } catch (Exception e) {
            return CommandApprovalDecision.deny();
        } finally {
            pendingCommandApproval = null;
        }
    }

    /**
     * 取消时拒绝正在等待的命令审批。
     */
    private void denyPendingCommandApproval() {
        var pending = pendingCommandApproval;
        if (pending == null) return;
        pendingCommandApproval = null;
        pending.future().complete(CommandApprovalDecision.deny());
    }

    /**
     * 命令审批按键。
     * 1 / y 允许本次请求里的主机和外部路径；
     * 3–9 只允许对应编号的单个主机；
     * 2 / n / ESC / 回车拒绝；
     * 0x03（Ctrl+C）取消整轮。
     */
    private void handleCommandApprovalKey(int c) {
        var pending = pendingCommandApproval;
        if (pending == null) return;
        CommandApprovalDecision decision = switch (c) {
            case '1', 'y', 'Y' -> new CommandApprovalDecision(
                    true,
                    pending.request().networkHosts(),
                    pending.request().needsNetwork() && pending.request().networkHosts().isEmpty(),
                    pending.request().outsidePaths(),
                    com.agentcode.permissions.CommandRemember.NONE);
            case 't', 'T' -> pending.request().canRemember()
                    ? new CommandApprovalDecision(
                        true,
                        pending.request().networkHosts(),
                        pending.request().needsNetwork() && pending.request().networkHosts().isEmpty(),
                        pending.request().outsidePaths(),
                        com.agentcode.permissions.CommandRemember.TURN)
                    : null;
            case 'a', 'A' -> pending.request().canRemember()
                    ? new CommandApprovalDecision(
                        true,
                        pending.request().networkHosts(),
                        pending.request().needsNetwork() && pending.request().networkHosts().isEmpty(),
                        pending.request().outsidePaths(),
                        com.agentcode.permissions.CommandRemember.ALWAYS)
                    : null;
            case '3', '4', '5', '6', '7', '8', '9' -> selectedHostDecision(pending.request(), c - '3');
            // 0x1B = ESC，0x0D / 0x0A = 回车。审批层默认拒绝，避免误触提交。
            case '2', 'n', 'N', 0x1B, 0x0D, 0x0A -> CommandApprovalDecision.deny();
            case 0x03 -> {
                cancelAgent();
                yield null;
            }
            default -> null;
        };
        if (c == 0x03) return;
        if (decision == null) return;
        pendingCommandApproval = null;
        pending.future().complete(decision);
        render();
    }

    private static CommandApprovalDecision selectedHostDecision(CommandApprovalRequest request, int index) {
        if (request.networkHosts().size() <= 1 || index < 0 || index >= request.networkHosts().size()) {
            return null;
        }
        // 编号只记住对应主机，不顺带放开外部路径。
        return new CommandApprovalDecision(true, List.of(request.networkHosts().get(index)), false, List.of(),
            com.agentcode.permissions.CommandRemember.NONE);
    }

    /**
     * 敏感读取确认：1 / y 允许，2 / n / ESC / 回车拒绝，Ctrl+C 取消本轮。
     */
    private void handleSecretReadKey(int c) {
        var pending = pendingSecretRead;
        if (pending == null) return;
        SecretReadDecision decision = switch (c) {
            case '1', 'y', 'Y' -> SecretReadDecision.allow();
            case '2', 'n', 'N', 0x1B, 0x0D, 0x0A -> SecretReadDecision.deny();
            case 0x03 -> {
                cancelAgent();
                yield null;
            }
            default -> null;
        };
        if (c == 0x03) return;
        if (decision == null) return;
        pendingSecretRead = null;
        pending.future().complete(decision);
        render();
    }

    /**
     * 计划确认按键。
     * 1 执行并继续询问，2 本轮按编辑执行，3 退回修改，
     * 4 / ESC / 回车停止。Ctrl+C 取消本轮。
     */
    private void handlePlanConfirmKey(int c) {
        var pending = pendingPlanConfirm;
        if (pending == null) return;
        PlanConfirmChoice choice = switch (c) {
            case '1' -> PlanConfirmChoice.EXECUTE_ASK;
            case '2' -> PlanConfirmChoice.EXECUTE_EDIT_TURN;
            case '3' -> PlanConfirmChoice.REVISE;
            case '4', 0x1B, 0x0D, 0x0A -> PlanConfirmChoice.STOP;
            case 0x03 -> {
                cancelAgent();
                yield null;
            }
            default -> null;
        };
        if (c == 0x03) return;
        if (choice == null) return;
        pendingPlanConfirm = null;
        pending.future().complete(new PlanConfirmDecision(choice));
        render();
    }

    private void denyPendingDeliveryConfirm() {
        var pending = pendingDeliveryConfirm;
        if (pending == null) return;
        pendingDeliveryConfirm = null;
        pending.future().complete(new com.agentcode.delivery.DeliveryConfirmDecision(
                com.agentcode.delivery.DeliveryConfirmChoice.STOP));
    }

    com.agentcode.delivery.DeliveryConfirmDecision askDeliveryConfirm(
            com.agentcode.delivery.DeliveryConfirmRequest request) {
        var future = new CompletableFuture<com.agentcode.delivery.DeliveryConfirmDecision>();
        pendingDeliveryConfirm = new PendingDeliveryConfirm(request, future);
        render();
        try {
            return future.get(PERMISSION_TIMEOUT_SECS, TimeUnit.SECONDS);
        } catch (Exception e) {
            return new com.agentcode.delivery.DeliveryConfirmDecision(
                    com.agentcode.delivery.DeliveryConfirmChoice.STOP);
        } finally {
            pendingDeliveryConfirm = null;
        }
    }

    private void handleDeliveryConfirmKey(int c) {
        var pending = pendingDeliveryConfirm;
        if (pending == null) return;
        String kind = pending.request() == null ? "document" : pending.request().kind();
        com.agentcode.delivery.DeliveryConfirmChoice choice = switch (c) {
            case '1' -> switch (kind) {
                case "path" -> com.agentcode.delivery.DeliveryConfirmChoice.ENTER;
                case "resume" -> com.agentcode.delivery.DeliveryConfirmChoice.RESUME;
                case "baseline" -> com.agentcode.delivery.DeliveryConfirmChoice.CONFIRM_BASELINE;
                case "accept" -> com.agentcode.delivery.DeliveryConfirmChoice.CLOSE;
                default -> com.agentcode.delivery.DeliveryConfirmChoice.CONFIRM;
            };
            case '2' -> switch (kind) {
                case "path" -> com.agentcode.delivery.DeliveryConfirmChoice.DAILY;
                case "resume" -> com.agentcode.delivery.DeliveryConfirmChoice.NEW_TASK;
                case "accept" -> com.agentcode.delivery.DeliveryConfirmChoice.REVISE;
                case "baseline" -> com.agentcode.delivery.DeliveryConfirmChoice.STOP;
                default -> com.agentcode.delivery.DeliveryConfirmChoice.REVISE;
            };
            case '3', '4', 0x1B, 0x0D, 0x0A -> com.agentcode.delivery.DeliveryConfirmChoice.STOP;
            case 0x03 -> {
                cancelAgent();
                yield null;
            }
            default -> null;
        };
        if (c == 0x03) return;
        if (choice == null) return;
        pendingDeliveryConfirm = null;
        pending.future().complete(new com.agentcode.delivery.DeliveryConfirmDecision(choice));
        render();
    }

    /**
     * 在工作线程阻塞等待 Diff 审查。超时按拒绝写入处理。
     */
    FileReviewDecision askFileReview(FileReviewRequest request) {
        var future = new CompletableFuture<FileReviewDecision>();
        pendingReview = new PendingReview(request, future);
        render();
        try {
            return future.get(PERMISSION_TIMEOUT_SECS, TimeUnit.SECONDS);
        } catch (Exception e) {
            return FileReviewDecision.reject("审查超时，已拒绝写入");
        } finally {
            pendingReview = null;
            reviewFeedbackMode = false;
        }
    }

    /**
     * Diff 审查按键。反馈模式下收集拒绝原因；
     * 普通模式下 y 接受，n / ESC 拒绝，f 进入反馈输入。
     */
    private void handleReviewKey(int c) throws IOException {
        var pending = pendingReview;
        if (pending == null) return;
        if (reviewFeedbackMode) {
            switch (c) {
                // 0x03 = Ctrl+C：取消本轮。
                case 0x03 -> {
                    cancelAgent();
                    return;
                }
                // 0x0D / 0x0A = 回车：提交拒绝原因。
                case 0x0D, 0x0A -> {
                    String feedback = reviewFeedbackInput.toString().trim();
                    reviewFeedbackMode = false;
                    pendingReview = null;
                    pending.future().complete(FileReviewDecision.reject(feedback));
                    render();
                    return;
                }
                // 0x7F / 0x08 = Backspace。
                case 0x7F, 0x08 -> {
                    if (reviewFeedbackInput.length() > 0) {
                        reviewFeedbackInput.setLength(reviewFeedbackInput.length() - 1);
                        render();
                    }
                    return;
                }
                default -> {
                    if (c >= 0x20) {
                        reviewFeedbackInput.append(Character.toChars(c));
                        render();
                    }
                }
            }
            return;
        }
        switch (c) {
            case 0x03 -> cancelAgent();
            case 'y', 'Y' -> {
                pendingReview = null;
                pending.future().complete(FileReviewDecision.accept());
                render();
            }
            // 0x1B = ESC：拒绝本次写入。
            case 'n', 'N', 0x1B -> {
                pendingReview = null;
                pending.future().complete(FileReviewDecision.reject(null));
                render();
            }
            case 'f', 'F' -> {
                reviewFeedbackMode = true;
                reviewFeedbackInput.setLength(0);
                render();
            }
            default -> {
            }
        }
    }

    /**
     * 取消异常路径上如果消息列表还没有中断标记，就补一条，避免会话看起来像正常结束。
     */
    private void appendInterruptedIfMissing() {
        if (!messages.isEmpty()
                && messages.getLast() instanceof ChatMessage.AssistantMessage last
                && "(Interrupted)".equals(last.content())) {
            return;
        }
        messages.add(new ChatMessage.AssistantMessage("(Interrupted)"));
    }

    // --- 斜杠命令实现（由 TuiCommands 调用） ---

    /**
     * 切换当前模型并重建 AgentLoop。设置写入失败时仍保留本次切换结果。
     */
    void switchModel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Usage: /model <name>"));
            return;
        }
        if (isBusy) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "本轮仍在进行，请等本轮结束后再切换模型。"));
            return;
        }
        config = config.withModel(modelName);
        rebuildAdapterAndLoop();
        String display = modelName();
        try {
            ConfigLoader.writeUserSettings(config);
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    "Switched model to " + display + " and saved to " + RuntimeConfig.homeDir().resolve("settings.json")));
        } catch (Exception error) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    "Switched model to " + display + ", but could not save settings: " + error.getMessage()));
        }
    }

    /** 切换协议并重建适配器。本轮进行中拒绝，新配置从下一轮生效。 */
    void switchProtocol(String input) {
        boolean effort = com.agentcode.command.EffortCommands.isEffortCommand(input);
        if (isBusy) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    effort ? "本轮仍在进行，请等本轮结束后再切换推理强度。" : "本轮仍在进行，请等本轮结束后再切换协议。"));
            return;
        }
        com.agentcode.command.ProtocolCommands.Result result;
        if (effort) {
            var switched = com.agentcode.command.EffortCommands.handle(input, config);
            result = new com.agentcode.command.ProtocolCommands.Result(
                    switched.handled(), switched.message(), switched.updatedConfig());
        } else {
            result = com.agentcode.command.ProtocolCommands.handle(input, config);
        }
        if (result.updatedConfig() == null) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, result.message()));
            return;
        }
        config = result.updatedConfig();
        rebuildAdapterAndLoop();
        try {
            ConfigLoader.writeUserSettings(config);
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    result.message() + " and saved to " + RuntimeConfig.homeDir().resolve("settings.json")));
        } catch (Exception error) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    result.message() + ", but could not save settings: " + error.getMessage()));
        }
    }

    private void rebuildAdapterAndLoop() {
        model = ModelAdapterFactory.create(config, tools, mockFlag);
        roleModels = new com.agentcode.model.RoleModelRegistry(config, tools, mockFlag, model);
        com.agentcode.tools.ExploreTool.bindModel(tools, roleModels.exploreAdapter());
        loop = newAgentLoop();
    }

    /**
     * 按当前工作区和权限摘要组装系统提示。
     */
    String systemPrompt() {
        if (promptAssembler == null) {
            return InstructionLoader.systemPrompt(cwd, permissions.summary());
        }
        PathRuleService.defaultFor(cwd).reload(cwd);
        StrategySnapshot snapshot = strategy == null ? StrategySnapshot.NONE : strategy.nextTurnSnapshot();
        var hint = new com.agentcode.context.RepoMapRankHint(
                "", editTracker == null ? java.util.List.of() : editTracker.paths());
        return promptAssembler.assemble(cwd, permissions.summary(), snapshot, hint);
    }

    void bindStrategyForCurrentSession() {
        effortFallback = new com.agentcode.config.EffortFallbackState();
        turnMetrics = new com.agentcode.evaluation.TurnMetricsRecorder(sessions == null || sessionId == null
                ? null : new com.agentcode.evaluation.TurnMetricsStore(sessions.sessionDirectory()), sessionId);
        if (loop != null) {
            loop.setTurnMetricsRecorder(turnMetrics);
            if (config != null) loop.setEffortSettings(config.reasoningEffort(), effortFallback);
        }
        if (sessions == null || sessionId == null) {
            strategy = SessionStrategyState.inMemory(sessionId == null ? "memory" : sessionId);
            editTracker = com.agentcode.tool.SessionEditTracker.inMemory(sessionId == null ? "memory" : sessionId);
            evidenceLedger = com.agentcode.session.EvidenceLedger.inMemory(cwd);
            return;
        }
        strategy = SessionStrategyState.load(new SessionStrategyStore(sessions.sessionDirectory()), sessionId);
        editTracker = com.agentcode.tool.SessionEditTracker.load(sessions.sessionDirectory(), sessionId);
        evidenceLedger = com.agentcode.session.EvidenceLedger.load(sessions.sessionDirectory(), sessionId, cwd);
        experience = new ExperienceRecorder(sessionId, new ExperienceChainStore(sessions.sessionDirectory()));
        if (loop != null) {
            loop.setSessionStrategyState(strategy);
            loop.setExperienceRecorder(experience);
            loop.setSessionEditTracker(editTracker);
            loop.setEvidenceLedger(evidenceLedger);
        }
    }

    String strategyIdleNotice() {
        if (isBusy() || strategy == null) return "";
        return strategy.noticeForIdle().display();
    }

    String experienceView() {
        if (experience == null) return "还没有可查看的记录。请先完成一轮任务。";
        return experience.view(isBusy());
    }

    /**
     * 汇总已配置 MCP 服务器的传输方式和工具列表，供 /mcp 展示。
     */
    String mcpStatus() {
        if (mcpCatalog != null) {
            var status = mcpCatalog.statusFor(cwd);
            if (status.servers().isEmpty() && status.errors().isEmpty()) {
                return "No MCP servers configured.";
            }
            var sb = new StringBuilder();
            for (String error : status.errors()) sb.append("error: ").append(error).append("\n");
            for (var server : status.statuses()) {
                sb.append(server.name()).append(" [").append(server.source()).append("] ")
                        .append(server.ok() ? "ok" : "error");
                if (!server.error().isBlank()) sb.append(" ").append(server.error());
                sb.append("\n");
            }
            return sb.toString().trim();
        }
        var service = new McpService(new ManagementStore(), cwd);
        var servers = service.configuredServers();
        if (servers.isEmpty()) {
            return "No MCP servers configured.";
        }
        var toolsByServer = new java.util.LinkedHashMap<String, List<String>>();
        var errorsByServer = new java.util.LinkedHashMap<String, String>();
        for (var tool : service.listTools()) {
            if ("(error)".equals(tool.name())) {
                errorsByServer.put(tool.serverName(), tool.description());
            } else {
                toolsByServer.computeIfAbsent(tool.serverName(), ignored -> new ArrayList<>()).add(tool.name());
            }
        }

        var sb = new StringBuilder();
        for (var server : servers) {
            var names = toolsByServer.getOrDefault(server.name(), List.of());
            String status = errorsByServer.containsKey(server.name()) ? "error" : "ok";
            String transport = server.isHttp() ? "http" : "stdio/" + server.protocol();
            sb.append(server.name())
                    .append(" [").append(status).append("] ")
                    .append(transport)
                    .append(" tools=").append(names.size());
            if (errorsByServer.containsKey(server.name())) {
                sb.append("\n  error: ").append(errorsByServer.get(server.name()));
            } else if (!names.isEmpty()) {
                sb.append("\n  ").append(String.join(", ", names));
            }
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    /**
     * 供 /permissions 展示当前权限摘要。
     */
    String permissionsSummary() {
        return permissions.describePermissions();
    }

    /**
     * 清空当前会话并回到项目根目录。网络授权和模式一并重置。
     */
    void newSession() {
        networkGrants = new SessionNetworkGrants();
        configureExecutionWorkspace(projectCwd);
        sessionId = UUID.randomUUID().toString().substring(0, 8);
        delivery = new com.agentcode.delivery.DeliveryController(cwd);
        restoreDelivery();
        bindStrategyForCurrentSession();
        messages.clear();
        messages.add(new ChatMessage.SystemMessage(systemPrompt()));
        savedCount = 1;
        mode.restore(AgentMode.ASK, AgentMode.ASK);
        clearEntries();
        transcriptScrollOffset = 0;
        transcriptAutoScroll = true;
        addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Session cleared. Starting fresh."));
    }

    /**
     * 把当前消息复制成新会话。标题冲突时在 _fork 后追加序号。
     */
    void forkSession() {
        var newId = UUID.randomUUID().toString().substring(0, 8);
        try {
            String forkName = null;
            try {
                var summaries = sessions.list();
                String currentTitle = "(untitled)";
                for (var s : summaries) {
                    if (s.id().equals(sessionId)) {
                        currentTitle = s.title();
                        break;
                    }
                }
                String base = currentTitle + "_fork";
                forkName = base;
                int counter = 1;
                boolean taken;
                do {
                    taken = false;
                    for (var s : summaries) {
                        if (s.title().equals(forkName)) {
                            taken = true;
                            break;
                        }
                    }
                    if (taken) {
                        counter++;
                        forkName = base + counter;
                    }
                } while (taken);
            } catch (Exception ignored) {
            }
            persistMode();
            persistDelivery();
            sessions.createFork(newId, sessionId, messages.size(),
                    forkName == null ? "(untitled)_fork" : forkName, messages, 1);
            com.agentcode.session.EvidenceLedger.fork(sessions.sessionDirectory(), sessionId, newId, cwd);
            savedCount = messages.size();
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    "Forked " + (forkName != null ? "as \"" + forkName + "\" " : "") + "into session " + newId));
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Fork failed: " + e.getMessage()));
        }
    }

    /**
     * 重命名当前会话。失败只写入会话记录，不中断界面。
     */
    void renameSession(String title) {
        try {
            sessions.rename(sessionId, title);
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Renamed session to " + title));
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Rename failed: " + e.getMessage()));
        }
    }

    /**
     * 打开会话选择器。没有已保存会话时只提示，不进入选择状态。
     */
    void openSessionPicker() {
        try {
            var summaries = sessions.list();
            if (summaries.isEmpty()) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, "No saved sessions found."));
                render();
            } else {
                List<SessionStore.ProjectMeta> projects = List.of();
                try {
                    projects = SessionStore.listAllProjects();
                } catch (Exception ignored) {
                }
                sessionPicker = new SessionPickerState(summaries, 0, -1, false, projects, 0, null);
                render();
            }
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Error listing sessions: " + e.getMessage()));
            render();
        }
    }

    /**
     * 按 id 恢复会话。恢复前丢掉上一会话的网络授权，并切到该会话绑定的工作区。
     */
    void resumeSessionById(String target) {
        try {
            var loaded = sessions.load(target);
            if (loaded == null || loaded.isEmpty()) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, "找不到要恢复的会话：" + target + "。会话现在保存在 ~/.agentcode。"));
            } else {
                // 恢复会话不得继承上一会话已允许的主机。
                networkGrants = new SessionNetworkGrants();
                switchToSessionWorkspace(target);
                sessionId = target;
                bindStrategyForCurrentSession();
                messages.clear();
                messages.add(new ChatMessage.SystemMessage(systemPrompt()));
                messages.addAll(loaded);
                savedCount = messages.size();
                restoreMode();
                restoreDelivery();
                clearEntries();
                transcriptScrollOffset = 0;
                transcriptAutoScroll = true;
                for (var entry : TranscriptEntry.fromMessages(messages)) {
                    addEntry(entry);
                }
                addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                        "Session " + sessionId + " resumed (" + loaded.size() + " messages)."));
            }
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Resume failed: " + e.getMessage()));
        }
    }

    /**
     * 手动压缩上下文。压缩在工作线程执行，期间事件循环仍可取消或滚动。
     */
    void runCompact() {
        if (messages.size() <= 2) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Not enough conversation to compress."));
            render();
            return;
        }
        isBusy = true;
        busyStartedAtMillis = System.currentTimeMillis();
        statusText = "正在压缩上下文";
        render();

        agentFuture = CompletableFuture.runAsync(() -> {
            try {
                int before = messages.size();
                var result = CompactService.compactWithStats(messages, 8, 200_000, cwd, model);
                messages.clear();
                messages.addAll(result.messages());
                if (result.summary() != null) {
                    sessions.appendCompactBoundary(sessionId, result.summary(), "manual",
                            result.tokensBefore(), result.tokensAfter());
                    savedCount = messages.size();
                } else {
                    savedCount = Math.min(savedCount, messages.size());
                }
                var stats = result.tokensBefore() > 0
                        ? "Compacted messages: " + before + " -> " + messages.size()
                        : "Could not compress further.";
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, stats));
                if (result.tokensBefore() > 0) {
                    int savedTokens = Math.max(0, result.tokensBefore() - result.tokensAfter());
                    int savedPct = Math.max(1, (int) ((double) savedTokens / result.tokensBefore() * 100));
                    compactNotification = "ctx -" + savedPct + "% (saved " + savedTokens + " tokens)";
                }
            } catch (Throwable e) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Compression failed: " + e.getMessage()));
            } finally {
                isBusy = false;
                busyStartedAtMillis = 0;
                agentFuture = null;
                statusText = null;
                render();
            }
        });
    }

    // --- AgentLoop 监听器 ---
    // 回调来自工作线程。这里只更新界面状态并触发重绘，不在回调里等待按键。

    private final AgentLoopListener listener = new AgentLoopListener() {
        @Override
        public void onContextStats(ContextStats stats) {
            contextStats = stats;
            render();
        }

        @Override
        public void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {
            turnToolCalls = toolCalls;
            if ("running_tool".equals(phase)) statusText = "正在执行 " + (detail == null ? "" : detail);
            else if ("compacting".equals(phase)) statusText = "正在压缩上下文";
            else statusText = "正在等待模型";
            statusLineText = statusText;
            updateStatusLine();
            render();
        }

        public void onAutoCompact(CompactService.CompactResult result) {
            // 自动压缩发生在主模型步骤之前，必须先落盘，再提示用户。
            persistAutoCompact(result);
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    "Context auto-compressed: " + result.removedCount() + " messages summarized."));
            if (result.tokensBefore() > 0) {
                int savedTokens = Math.max(0, result.tokensBefore() - result.tokensAfter());
                int savedPct = Math.max(1, (int) ((double) savedTokens / result.tokensBefore() * 100));
                compactNotification = "ctx -" + savedPct + "% (saved " + savedTokens + " tokens)";
            }
            render();
        }

        @Override
        public void onProgressMessage(String content) {
            // 进度文案同时写入状态行和本轮轨迹。
            if (content != null && !content.isBlank()) {
                statusText = content;
                recordProgressTrace(content);
                statusLineText = content;
                updateStatusLine();
                render();
            }
        }

        @Override
        public void onThinkingDelta(String delta) {
            // 思考增量只更新状态区，不写入会话记录。
            if (delta == null || delta.isEmpty()) return;
            thinkingBuffer.append(delta);
            thinkingText = thinkingBuffer.toString();
            if (statusText == null) {
                statusText = "正在等待模型";
                statusLineText = statusText;
            }
            render();
        }

        private final StringBuilder thinkingBuffer = new StringBuilder();

        @Override
        public void onAssistantDelta(String delta) {
            // 第一个增量到达后，把思考文本清掉，并就地更新同一条助手记录。
            thinkingBuffer.setLength(0);
            thinkingText = null;
            if (delta == null || delta.isEmpty()) return;
            synchronized (transcript) {
                transcript.removeIf(e -> e instanceof TranscriptEntry.Status);
                materializeProgressTraceLocked();

                if (streamingAssistantEntryId == null) {
                    streamingAssistantEntryId = nextEntryId++;
                    streamingAssistantBuffer.setLength(0);
                    transcript.add(new TranscriptEntry.Assistant(streamingAssistantEntryId, ""));
                }
                streamingAssistantBuffer.append(delta);
                for (int i = transcript.size() - 1; i >= 0; i--) {
                    var entry = transcript.get(i);
                    if (entry instanceof TranscriptEntry.Assistant a && a.id() == streamingAssistantEntryId) {
                        transcript.set(i, new TranscriptEntry.Assistant(a.id(), streamingAssistantBuffer.toString()));
                        break;
                    }
                }
            }
            transcriptDirty = true;
            transcriptAutoScroll = true;
            render();
        }

        @Override
        public void onAssistantMessage(String content) {
            // 若前面已经有流式条目，用完整文本覆盖；否则新增一条助手消息。
            if (content != null && !content.isBlank()) {
                if (streamingAssistantEntryId != null) {
                    synchronized (transcript) {
                        transcript.removeIf(e -> e instanceof TranscriptEntry.Status);
                        materializeProgressTraceLocked();

                        for (int i = transcript.size() - 1; i >= 0; i--) {
                            var entry = transcript.get(i);
                            if (entry instanceof TranscriptEntry.Assistant a && a.id() == streamingAssistantEntryId) {
                                transcript.set(i, new TranscriptEntry.Assistant(a.id(), content));
                                break;
                            }
                        }
                        streamingAssistantEntryId = null;
                        streamingAssistantBuffer.setLength(0);
                    }
                    transcriptDirty = true;
                    render();
                    return;
                }
                clearStatusLine();
                materializeProgressTrace();
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, content));
                render();
            }
        }

        @Override
        public void onToolStart(String toolName, JsonNode input) {
            // 工具开始时只更新状态和进度轨迹，真正结果等 onToolResult。
            runningToolName = toolName;
            statusText = "正在执行 " + toolName;
            statusLineText = "正在执行 " + toolName;
            recordProgressTrace(TuiRenderer.PROGRESS_RUNNING, "Running " + toolName);
            updateStatusLine();
            render();
        }

        @Override
        public void onToolResult(String toolName, String output, boolean isError) {
            // 工具结束后把 Running 行改成完成状态，并记下最近工具。
            runningToolName = null;
            recentTools.addLast(new ToolStatus(toolName, isError));
            if (recentTools.size() > 10) recentTools.removeFirst();
            statusText = "正在等待模型";
            statusLineText = "Processed " + toolName + " (" + recentTools.size() + " total)";
            completeProgressTrace(toolName, isError);
            // 失败原因写入进度轨迹，钩子拒绝时用户不用只看到 Failed。
            if (isError && output != null && !output.isBlank()) {
                recordProgressTrace(TuiRenderer.PROGRESS_ERROR, normalizeProgressLine(output));
            }
            updateStatusLine();
            transcriptDirty = true;
            render();
        }

        @Override
        public void onVerifyStart(String command) {
            String line = "正在验证：" + (command == null ? "" : command);
            statusText = line;
            statusLineText = line;
            recordProgressTrace(TuiRenderer.PROGRESS_SUCCESS, line);
            updateStatusLine();
            transcriptDirty = true;
            render();
        }

        @Override
        public void onVerifyResult(com.agentcode.tool.VerificationOutcome outcome) {
            if (outcome == null) return;
            String line = outcome.display();
            statusText = line;
            statusLineText = line;
            boolean failed = outcome.status() != com.agentcode.tool.VerificationStatus.PASSED;
            for (String part : line.split("\n")) {
                if (!part.isBlank()) {
                    recordProgressTrace(failed ? TuiRenderer.PROGRESS_ERROR : TuiRenderer.PROGRESS_SUCCESS, part);
                }
            }
            updateStatusLine();
            transcriptDirty = true;
            render();
        }

        @Override
        public void onTestResult(TestRunResult result) {
            // 测试结论单独进进度区，避免用户只能从命令退出码里猜。
            if (result == null) return;
            String line = result.displayLine();
            statusText = line;
            statusLineText = line;
            recordProgressTrace(result.passed() ? TuiRenderer.PROGRESS_SUCCESS : TuiRenderer.PROGRESS_ERROR, line);
            if (!result.passed() && result.summary() != null && !result.summary().isBlank()) {
                for (String summaryLine : result.summary().split("\n")) {
                    if (!summaryLine.isBlank()) {
                        recordProgressTrace(TuiRenderer.PROGRESS_ERROR, summaryLine);
                    }
                }
            }
            updateStatusLine();
            transcriptDirty = true;
            render();
        }

        @Override
        public void onTurnComplete(List<ChatMessage> allMessages, int turnStartIndex) {
            // 反思放到另一个异步任务，避免拖住本轮收尾。
            var messages = List.copyOf(allMessages);
            CompletableFuture.runAsync(() -> {
                try {
                    var reflection = ReflectionService.reflectTurn(messages, model, cwd, turnStartIndex, null);
                    reflection.entry().ifPresent(memory -> {
                        addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                                "[reflection] saved: " + memory.title()));
                    });
                    if (experience != null) experience.completeTurn(reflection);
                } catch (Exception e) {
                    System.err.println("[reflection] error: " + e.getMessage());
                }
            });
        }
    };

    // --- 进度轨迹 ---

    private void recordProgressTrace(String line) {
        recordProgressTrace(TuiRenderer.PROGRESS_INFO, line);
    }

    /**
     * 追加一条进度。连续重复行丢掉；最多保留 12 条，避免轨迹无限增长。
     */
    private void recordProgressTrace(String state, String line) {
        if (line == null || line.isBlank()) return;
        synchronized (turnProgressTrace) {
            String cleaned = state + normalizeProgressLine(Ansi.stripAnsi(line));
            if (!turnProgressTrace.isEmpty() && turnProgressTrace.getLast().equals(cleaned)) return;
            turnProgressTrace.add(cleaned);
            if (turnProgressTrace.size() > 12) {
                turnProgressTrace.removeFirst();
            }
        }
    }

    /**
     * 把对应的 Running 行改成成功或失败。找不到原行时再追加一条完成记录。
     */
    private void completeProgressTrace(String toolName, boolean isError) {
        String runningLine = TuiRenderer.PROGRESS_RUNNING + "Running " + normalizeProgressLine(toolName);
        String completedLine = (isError ? TuiRenderer.PROGRESS_ERROR : TuiRenderer.PROGRESS_SUCCESS)
                + (isError ? "Failed " : "Processed ")
                + normalizeProgressLine(toolName);
        synchronized (turnProgressTrace) {
            for (int i = turnProgressTrace.size() - 1; i >= 0; i--) {
                if (turnProgressTrace.get(i).equals(runningLine)) {
                    turnProgressTrace.set(i, completedLine);
                    return;
                }
            }
        }
        recordProgressTrace(isError ? TuiRenderer.PROGRESS_ERROR : TuiRenderer.PROGRESS_SUCCESS,
                (isError ? "Failed " : "Processed ") + toolName);
    }

    /**
     * 进度行压成单行，去掉 ANSI 和控制空白，避免打乱状态区布局。
     */
    private static String normalizeProgressLine(String line) {
        return line
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replaceAll("[\\t\\x0B\\f ]+", " ")
                .trim();
    }

    /**
     * 把当前进度轨迹写入会话记录。调用方未持有 transcript 锁时走这里。
     */
    private void materializeProgressTrace() {
        synchronized (transcript) {
            materializeProgressTraceLocked();
        }
    }

    /**
     * 已持有 transcript 锁。进度块插在对应助手消息前面，并保持同一条目 id。
     */
    private void materializeProgressTraceLocked() {
        String body;
        synchronized (turnProgressTrace) {
            if (turnProgressTrace.isEmpty()) return;
            var lines = new ArrayList<>(turnProgressTrace);
            body = String.join("\n", lines);
        }
        if (progressTraceEntryId == null) {
            progressTraceEntryId = nextEntryId++;
            transcript.add(progressInsertIndexLocked(), new TranscriptEntry.Progress(progressTraceEntryId, body));
        } else {
            TranscriptEntry.Progress updated = null;
            for (int i = transcript.size() - 1; i >= 0; i--) {
                var entry = transcript.get(i);
                if (entry instanceof TranscriptEntry.Progress p && p.id() == progressTraceEntryId) {
                    updated = new TranscriptEntry.Progress(p.id(), body);
                    transcript.remove(i);
                    break;
                }
            }
            if (updated != null) {
                transcript.add(progressInsertIndexLocked(), updated);
            } else {
                transcript.add(progressInsertIndexLocked(), new TranscriptEntry.Progress(progressTraceEntryId, body));
            }
        }
        transcriptDirty = true;
    }

    /**
     * 进度块插在正在流式输出的助手消息前；没有流式条目时插在最后一条助手消息前。
     */
    private int progressInsertIndexLocked() {
        Integer targetAssistantId = streamingAssistantEntryId;
        if (targetAssistantId == null) {
            for (int i = transcript.size() - 1; i >= 0; i--) {
                var entry = transcript.get(i);
                if (entry instanceof TranscriptEntry.Assistant a) {
                    targetAssistantId = a.id();
                    break;
                }
            }
        }
        if (targetAssistantId != null) {
            for (int i = 0; i < transcript.size(); i++) {
                var entry = transcript.get(i);
                if (entry instanceof TranscriptEntry.Assistant a && a.id() == targetAssistantId) {
                    return i;
                }
            }
        }
        return transcript.size();
    }

    /**
     * Ctrl+O：本轮还有实时进度时切换详情显示；
     * 否则展开或收起会话记录里最近一条进度块。
     */
    private void toggleLastProgressExpanded() {
        synchronized (turnProgressTrace) {
            if (!turnProgressTrace.isEmpty()) {
                showProgressDetails = !showProgressDetails;
                compactNotification = showProgressDetails ? "progress shown" : "progress hidden";
                render();
                return;
            }
        }
        Integer id = null;
        synchronized (transcript) {
            for (int i = transcript.size() - 1; i >= 0; i--) {
                if (transcript.get(i) instanceof TranscriptEntry.Progress p) {
                    id = p.id();
                    break;
                }
            }
        }
        if (id == null) return;
        if (expandedProgressEntries.contains(id)) {
            expandedProgressEntries.remove(id);
        } else {
            expandedProgressEntries.add(id);
        }
        transcriptDirty = true;
        render();
    }

    // --- 状态行 ---

    /**
     * 把状态行文本同步到 statusText。空白视为没有状态。
     */
    private void updateStatusLine() {
        String text = statusLineText;
        statusText = (text == null || text.isBlank()) ? null : text;
    }

    /**
     * 自动压缩后写入会话边界。若本轮还有未保存消息，先按压缩后的列表补存，
     * 再把 savedCount 对齐到压缩结果，避免下次重复追加。
     */
    private void persistAutoCompact(CompactService.CompactResult result) {
        if (sessions == null || sessionId == null || result == null || result.summary() == null || result.messages() == null) {
            return;
        }
        try {
            sessions.appendCompactBoundary(sessionId, result.summary(), "auto", result.tokensBefore(), result.tokensAfter());
            int pendingUnsaved = Math.max(0, messages.size() - savedCount);
            if (pendingUnsaved > 0) {
                // 自动压缩发生在主模型步骤之前，因此当前轮未保存消息就是最新尾部。
                int alreadySavedInCompacted = Math.max(1, result.messages().size() - pendingUnsaved);
                sessions.save(sessionId, result.messages(), alreadySavedInCompacted);
            }
            savedCount = result.messages().size();
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                    "Warning: auto-compact persistence failed: " + e.getMessage()));
        }
    }

    private void clearStatusLine() {
        statusLineText = null;
        statusText = null;
    }

    /**
     * /progress 命令入口。没有进度轨迹时只提示，不切换显示。
     */
    void toggleProgressDetails() {
        synchronized (turnProgressTrace) {
            if (turnProgressTrace.isEmpty()) {
                compactNotification = "no progress";
                render();
                return;
            }
        }
        showProgressDetails = !showProgressDetails;
        compactNotification = showProgressDetails ? "progress shown" : "progress hidden";
        render();
    }

    // --- 权限提示 ---

    /**
     * 在工作线程阻塞等待权限确认。超时或异常按拒绝一次处理，失败关闭。
     */
    private PermissionResponse askPermission(PermissionRequest request) {
        var future = new CompletableFuture<PermissionResponse>();
        pendingApproval = new PendingApproval(request, future, 0);
        render();
        try {
            return future.get(PERMISSION_TIMEOUT_SECS, TimeUnit.SECONDS);
        } catch (Exception e) {
            return new PermissionResponse(PermissionDecision.DENY_ONCE);
        } finally {
            pendingApproval = null;
        }
    }

    /**
     * 权限确认按键。反馈模式下收集拒绝原因；
     * 普通模式下 y/n 快捷允许或拒绝，数字键选对应选项，方向键移动高亮，回车确认。
     */
    private void handleApprovalKey(int c) throws IOException {
        var pa = pendingApproval;
        if (pa == null) return;
        var choices = pa.request().choices();

        if (approvalFeedbackMode) {
            switch (c) {
                // 0x03 = Ctrl+C：取消本轮。
                case 0x03 -> {
                    cancelAgent();
                    return;
                }
                // 0x0D / 0x0A = 回车：提交拒绝原因。空反馈按无说明拒绝。
                case 0x0D, 0x0A -> {
                    String fb = approvalFeedbackInput.toString().trim();
                    var pa2 = pendingApproval;
                    if (pa2 != null) {
                        approvalFeedbackMode = false;
                        pendingApproval = null;
                        pa2.future().complete(new PermissionResponse(PermissionDecision.DENY_WITH_FEEDBACK, fb.isEmpty() ? null : fb));
                    }
                    render();
                    return;
                }
                // 0x7F / 0x08 = Backspace。
                case 0x7F, 0x08 -> {
                    if (approvalFeedbackInput.length() > 0) {
                        approvalFeedbackInput.setLength(approvalFeedbackInput.length() - 1);
                        render();
                    }
                    return;
                }
                // 0x1B = ESC：单独按下时退出反馈模式，回到选项列表；方向键序列忽略。
                case 0x1B -> {
                    if (TuiInputParser.readEscapeSequence(c, terminal).equals("\033")) {
                        approvalFeedbackMode = false;
                        render();
                    }
                    return;
                }
                default -> {
                    if (c >= 0x20) {
                        approvalFeedbackInput.append(Character.toChars(c));
                        render();
                    }
                }
            }
            return;
        }

        switch (c) {
            case 0x03 -> {
                cancelAgent();
                return;
            }
            case 'y', 'Y' -> {
                int yi = choices.indexOf(PermissionDecision.ALLOW_ONCE);
                if (yi >= 0) {
                    compactNotification = null;
                    pendingApproval = null;
                    pa.future().complete(new PermissionResponse(PermissionDecision.ALLOW_ONCE));
                    render();
                }
            }
            case 'n', 'N' -> {
                if (choices.contains(PermissionDecision.DENY_ONCE)) {
                    compactNotification = null;
                    pendingApproval = null;
                    pa.future().complete(new PermissionResponse(PermissionDecision.DENY_ONCE));
                    render();
                }
            }
            // 数字 1–7 对应选项列表下标 0–6。选中“拒绝并反馈”时先进入反馈输入。
            case '1', '2', '3', '4', '5', '6', '7' -> {
                int pIdx = c - '1';
                if (pIdx >= 0 && pIdx < choices.size()) {
                    var pDecision = choices.get(pIdx);
                    if (pDecision == PermissionDecision.DENY_WITH_FEEDBACK) {
                        approvalFeedbackMode = true;
                        approvalFeedbackInput.setLength(0);
                        render();
                    } else {
                        compactNotification = null;
                        pendingApproval = null;
                        pa.future().complete(new PermissionResponse(pDecision));
                        render();
                    }
                }
            }
            // 0x1B = ESC：方向键移动高亮；单独 Escape 视为拒绝一次。
            case 0x1B -> {
                String es = TuiInputParser.readEscapeSequence(c, terminal);
                if (es.equals("\033[A") || es.equals("\033OA")) {
                    pendingApproval = new PendingApproval(pa.request(), pa.future(),
                            Math.max(0, pa.selectedIndex() - 1));
                    render();
                } else if (es.equals("\033[B") || es.equals("\033OB")) {
                    pendingApproval = new PendingApproval(pa.request(), pa.future(),
                            Math.min(choices.size() - 1, pa.selectedIndex() + 1));
                    render();
                } else if (es.equals("\033")) {
                    pendingApproval = null;
                    pa.future().complete(new PermissionResponse(PermissionDecision.DENY_ONCE));
                    render();
                }
            }
            // 回车确认当前高亮项。
            case 0x0D, 0x0A -> {
                if (pa.selectedIndex() >= 0 && pa.selectedIndex() < choices.size()) {
                    var decision = choices.get(pa.selectedIndex());
                    if (decision == PermissionDecision.DENY_WITH_FEEDBACK) {
                        approvalFeedbackMode = true;
                        approvalFeedbackInput.setLength(0);
                        render();
                    } else {
                        pendingApproval = null;
                        pa.future().complete(new PermissionResponse(decision));
                        render();
                    }
                }
            }
        }
    }

    // --- 会话选择器 ---

    /**
     * 从当前项目的选择器恢复会话。恢复前丢掉上一会话的网络授权。
     */
    private void loadSessionFromPicker(String target) {
        try {
            var loaded = sessions.load(target);
            if (loaded == null || loaded.isEmpty()) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, "找不到要恢复的会话：" + target + "。会话现在保存在 ~/.agentcode。"));
            } else {
                networkGrants = new SessionNetworkGrants();
                switchToSessionWorkspace(target);
                sessionId = target;
                bindStrategyForCurrentSession();
                messages.clear();
                messages.add(new ChatMessage.SystemMessage(systemPrompt()));
                messages.addAll(loaded);
                savedCount = messages.size();
                restoreMode();
                restoreDelivery();
                clearEntries();
                transcriptScrollOffset = 0;
                transcriptAutoScroll = true;
                for (var entry : TranscriptEntry.fromMessages(messages)) {
                    addEntry(entry);
                }
                addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                        "Session " + sessionId + " resumed (" + loaded.size() + " messages)."));
            }
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Resume failed: " + e.getMessage()));
        }
    }

    /**
     * 会话绑定了 worktree 时切到该目录，否则回到项目根目录。
     */
    private void switchToSessionWorkspace(String target) throws Exception {
        SessionStore.SessionSummary summary = sessions.list().stream()
                .filter(item -> item.id().equals(target)).findFirst().orElse(null);
        if (summary == null || summary.worktreePath() == null || summary.worktreePath().isBlank()) {
            configureExecutionWorkspace(projectCwd);
            return;
        }
        configureExecutionWorkspace(SessionWorkspace.resolve(projectCwd, summary));
    }

    /**
     * 测试用：不打开终端，只装配工作区、权限和审查提示。
     */
    void prepareHeadless() {
        configureExecutionWorkspace(projectCwd);
        if (sessions == null) sessions = new SessionStore(projectCwd);
        if (sessionId == null) sessionId = UUID.randomUUID().toString().substring(0, 8);
        if (strategy == null) bindStrategyForCurrentSession();
        if (messages.isEmpty()) {
            messages.add(new ChatMessage.SystemMessage(systemPrompt()));
            savedCount = 1;
        }
    }

    /** 测试入口：提交一行输入，走与交互相同的命令和本轮循环。 */
    void submitText(String text) {
        input = text == null ? "" : text;
        submitInput();
    }

    /**
     * 按执行目录重建权限管理和 AgentLoop。
     * 权限提示接到本类的阻塞确认，命令审批也走 TUI 提示。
     */
    private void configureExecutionWorkspace(Path workspace) {
        Path next = CanonicalPath.resolve(workspace);
        boolean switched = cwd != null && !cwd.equals(next);
        cwd = next;
        if (switched && evidenceLedger != null) evidenceLedger.switchWorkspace(cwd);
        permissions = new PermissionManager(cwd, new com.agentcode.permissions.PermissionStore(),
                new PermissionPrompt() {
                    @Override
                    public PermissionDecision ask(PermissionRequest req) {
                        return askPermission(req).decision();
                    }

                    @Override
                    public PermissionResponse askDetailed(PermissionRequest req) {
                        return askPermission(req);
                    }
                }, mode, new TuiCommandApprovalPrompt(this), networkGrants,
                com.agentcode.sandbox.CommandSandbox.systemDefault(), true);
        mode.bindPermissions(permissions);
        loop = newAgentLoop();
    }

    /**
     * 处理 /mode 一类命令，并把结果写进会话记录。
     */
    void applyModeCommand(String input) {
        String result = ModeCommands.handle(input, mode);
        persistMode();
        addEntry(new TranscriptEntry.Assistant(nextEntryId++, result));
    }

    /**
     * Shift+Tab 循环切换空闲模式。忙碌中的模式切换由 ModeController 自己拒绝。
     */
    private void cycleMode() {
        ModeChangeResult result = mode.switchIdle(mode.nextCycleMode());
        persistMode();
        addEntry(new TranscriptEntry.Assistant(nextEntryId++, result.message()
                + (mode.current() == AgentMode.PLAN || mode.current() == AgentMode.READONLY
                ? " 当前不能改文件。" : "")));
        render();
    }

    /**
     * 把当前模式写入会话文件。保存失败不能打断当前交互。
     */
    private void persistMode() {
        if (sessions == null || sessionId == null) return;
        try {
            sessions.appendAgentMode(sessionId, mode.current(), mode.modeBeforePlan());
        } catch (Exception ignored) {
            // 模式保存失败不能打断当前交互。
        }
        persistDelivery();
    }

    private void persistDelivery() {
        if (sessions == null || sessionId == null || delivery == null) return;
        try {
            String json = com.agentcode.delivery.DeliveryStateCodec.toJson(delivery.snapshot());
            if (!json.isBlank()) sessions.appendDeliveryState(sessionId, json);
        } catch (Exception ignored) {
            // 交付状态保存失败不能打断当前交互。
        }
    }

    private com.agentcode.delivery.DeliveryController ensureDelivery() {
        if (delivery == null) delivery = new com.agentcode.delivery.DeliveryController(cwd);
        return delivery;
    }

    private void restoreDelivery() {
        ensureDelivery();
        com.agentcode.delivery.DeliverySessionBinding.restore(delivery, sessions, sessionId);
        com.agentcode.delivery.DeliverySessionBinding.persist(delivery, sessions, sessionId);
    }

    /**
     * 恢复会话时读回模式。读失败则回到 ASK，避免带着未知模式继续。
     */
    private void restoreMode() {
        try {
            SessionStore.ModeSnapshot snapshot = sessions.loadMode(sessionId);
            mode.restore(snapshot.mode(), snapshot.previousMode());
        } catch (Exception ignored) {
            mode.restore(AgentMode.ASK, AgentMode.ASK);
        }
    }

    /**
     * 按当前模型、工具上下文和监听器创建 AgentLoop，并接上检查点和计划确认。
     */
    private AgentLoop newAgentLoop() {
        AgentLoop created = new AgentLoop(model, tools, toolContext(), maxSteps, listener,
                config.contextWindow());
        created.setTestRunStore(testRunStore);
        created.setHookService(new com.agentcode.hooks.HookService());
        created.setMediaAttachmentResolver(new com.agentcode.tools.MediaAttachmentResolver());
        com.agentcode.tools.ExploreTool.bindMaxSteps(tools, maxSteps);
        created.setCheckpointService(checkpointService);
        created.setPlanConfirmPrompt(new TuiPlanConfirmPrompt(this));
        created.setDeliveryController(ensureDelivery());
        created.setDeliveryConfirmPrompt(new TuiDeliveryConfirmPrompt(this));
        created.setRoleModelRegistry(roleModels());
        if (projectMapService == null) {
            projectMapService = new com.agentcode.context.ProjectMapService(repoMapService);
        }
        created.setProjectMapService(projectMapService);
        created.setPromptAssembler(promptAssembler);
        created.setRepoMapService(repoMapService);
        created.setSymbolIndexService(symbolIndexService);
        created.setSessionMcpCatalog(mcpCatalog);
        created.setSessionStrategyState(strategy);
        created.setExperienceRecorder(experience);
        created.setVerifyAfterEdit(true);
        created.setSessionEditTracker(editTracker);
        created.setEvidenceLedger(evidenceLedger);
        created.setEffortSettings(config.reasoningEffort(), effortFallback);
        created.setResponseSurface(com.agentcode.instructions.ResponseSurface.TEXT);
        created.setTurnMetricsRecorder(turnMetrics);
        if (checkpointService != null) {
            created.setTurnReviewService(new com.agentcode.tools.TurnReviewService(checkpointService,
                com.agentcode.tools.AcceptingTurnReviewPrompt.INSTANCE));
        }
        return created;
    }

    /**
     * 从其他项目的存储目录恢复会话。
     */
    private void loadSessionFromProject(String storageName, String target) {
        try {
            var loaded = SessionStore.loadSession(storageName, target);
            if (loaded == null || loaded.isEmpty()) {
                addEntry(new TranscriptEntry.Assistant(nextEntryId++, "找不到要恢复的会话：" + target + "。会话现在保存在 ~/.agentcode。"));
            } else {
                networkGrants = new SessionNetworkGrants();
                configureExecutionWorkspace(cwd == null ? projectCwd : cwd);
                sessionId = target;
                bindStrategyForCurrentSession();
                messages.clear();
                messages.add(new ChatMessage.SystemMessage(systemPrompt()));
                messages.addAll(loaded);
                savedCount = messages.size();
                restoreMode();
                restoreDelivery();
                clearEntries();
                transcriptScrollOffset = 0;
                transcriptAutoScroll = true;
                for (var entry : TranscriptEntry.fromMessages(messages)) {
                    addEntry(entry);
                }
                addEntry(new TranscriptEntry.Assistant(nextEntryId++,
                        "Session " + sessionId + " resumed from other project (" + loaded.size() + " messages)."));
            }
        } catch (Exception e) {
            addEntry(new TranscriptEntry.Assistant(nextEntryId++, "Resume failed: " + e.getMessage()));
        }
    }

    /**
     * 会话选择器按键。
     * 方向键移动，回车进入或恢复，Tab 在当前项目和其他项目之间切换，
     * d 第一次标记删除，再按一次才真正删除。
     */
    private void handleSessionPickerKey(int c) throws IOException {
        var sp = sessionPicker;
        if (sp == null) return;

        switch (c) {
            // 0x03 = Ctrl+C：选择器打开时直接退出 TUI。
            case 0x03 -> {
                running = false;
                return;
            }
            // 0x1B = ESC：方向键移动高亮；单独 Escape 关闭选择器。
            case 0x1B -> {
                String es = TuiInputParser.readEscapeSequence(c, terminal);
                if (es.equals("\033[A") || es.equals("\033OA")) {
                    if (sp.allProjects()) {
                        int idx = Math.max(0, sp.projectIndex() - 1);
                        sessionPicker = new SessionPickerState(sp.sessions(), sp.selectedIndex(), -1, true, sp.projects(), idx, null);
                    } else {
                        int idx = Math.max(0, sp.selectedIndex() - 1);
                        sessionPicker = new SessionPickerState(sp.sessions(), idx, -1, false, sp.projects(), sp.projectIndex(), null);
                    }
                    render();
                } else if (es.equals("\033[B") || es.equals("\033OB")) {
                    if (sp.allProjects()) {
                        int idx = Math.min(sp.projects().size() - 1, sp.projectIndex() + 1);
                        sessionPicker = new SessionPickerState(sp.sessions(), sp.selectedIndex(), -1, true, sp.projects(), idx, null);
                    } else {
                        int idx = Math.min(sp.sessions().size() - 1, sp.selectedIndex() + 1);
                        sessionPicker = new SessionPickerState(sp.sessions(), idx, -1, false, sp.projects(), sp.projectIndex(), null);
                    }
                    render();
                } else if (es.equals("\033")) {
                    sessionPicker = null;
                    render();
                }
            }
            // 回车：项目列表里进入该项目的会话；会话列表里恢复选中会话。
            case 0x0D, 0x0A -> {
                if (sp.allProjects()) {
                    if (sp.projectIndex() >= 0 && sp.projectIndex() < sp.projects().size()) {
                        var project = sp.projects().get(sp.projectIndex());
                        String storageName = project.storageName();
                        try {
                            var projectSessions = SessionStore.listSessions(storageName);
                            sessionPicker = new SessionPickerState(projectSessions, 0, -1, false,
                                    sp.projects(), sp.projectIndex(), storageName);
                        } catch (Exception e) {
                            sessionPicker = null;
                        }
                        render();
                    }
                } else {
                    if (sp.selectedIndex() >= 0 && sp.selectedIndex() < sp.sessions().size()) {
                        var session = sp.sessions().get(sp.selectedIndex());
                        sessionPicker = null;
                        if (sp.browseStorageName() != null) {
                            loadSessionFromProject(sp.browseStorageName(), session.id());
                        } else {
                            loadSessionFromPicker(session.id());
                        }
                        render();
                    }
                }
            }
            // 0x09 = Tab：在“当前项目会话”和“全部项目”之间切换。
            case 0x09 -> {
                if (sp.allProjects()) {
                    sessionPicker = new SessionPickerState(sp.sessions(), sp.selectedIndex(), -1, false,
                            sp.projects(), sp.projectIndex(), sp.browseStorageName());
                } else {
                    sessionPicker = new SessionPickerState(sp.sessions(), 0, -1, true,
                            sp.projects(), 0, sp.browseStorageName());
                }
                render();
            }
            // 第一次按 d 只进入确认；同一项再按一次才删除。移动高亮会清掉确认状态。
            case 'd', 'D' -> {
                if (sp.allProjects()) return;
                if (sp.deleteConfirmIndex() == sp.selectedIndex()) {
                    if (sp.selectedIndex() >= 0 && sp.selectedIndex() < sp.sessions().size()) {
                        var session = sp.sessions().get(sp.selectedIndex());
                        try {
                            deleteSessionFile(session.id());
                        } catch (Exception ignored) {
                        }
                        try {
                            var remaining = sessions.list();
                            if (remaining.isEmpty()) {
                                sessionPicker = null;
                            } else {
                                sessionPicker = new SessionPickerState(remaining, 0, -1, false, sp.projects(), sp.projectIndex(), null);
                            }
                        } catch (Exception e) {
                            sessionPicker = null;
                        }
                        render();
                    }
                } else {
                    sessionPicker = new SessionPickerState(sp.sessions(), sp.selectedIndex(), sp.selectedIndex(), false, sp.projects(), sp.projectIndex(), null);
                    render();
                }
            }
        }
    }

    /**
     * 按历史绝对路径规则拼出会话文件名后删除。目录名规则与 SessionStore 保持一致。
     */
    private void deleteSessionFile(String sessionId) throws Exception {
        String projectName = CanonicalPath.resolve(cwd).toString()
                .replaceAll("[/\\\\:]+", "-").replaceAll("^-+", "");
        Path file = RuntimeConfig.homeDir().resolve("projects")
                .resolve(projectName).resolve(sessionId + ".jsonl");
        java.nio.file.Files.deleteIfExists(file);
    }

    // --- 渲染 ---

    /**
     * 同步重绘。事件循环、工作线程和光标闪烁线程都会调用，必须串行。
     */
    private synchronized void render() {
        if (renderer == null) return;
        renderer.render(this);
    }
}
