package com.agentcode.cli;

import com.agentcode.config.ConfigLoader;
import com.agentcode.core.ChatMessage;
import com.agentcode.tui.TuiApp;
import com.agentcode.fs.CanonicalPath;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.Callable;

import picocli.CommandLine;

/**
 * 进程入口。解析参数并启动 CLI、TUI、Web 或无头任务。
 *
 * <p>运行时装配、会话持久化、斜杠命令和控制台输出交给相邻类，本类型只负责启动分流。
 */
@CommandLine.Command(name = "agentcode", mixinStandardHelpOptions = true,
        description = "AgentCode terminal coding assistant",
        subcommands = {McpCommand.class, SkillsCommand.class})
public class AgentCodeCli implements Callable<Integer> {

    @CommandLine.Option(names = "--tui", description = "Start the full-screen terminal UI")
    boolean tui;

    @CommandLine.Option(names = "--web", description = "Start the local Web UI")
    boolean web;

    @CommandLine.Option(names = "--web-port", defaultValue = "0", description = "Web UI port (0 chooses a free local port)")
    int webPort;

    @CommandLine.Option(names = "--mock", description = "Use the offline mock model")
    boolean mock;

    @CommandLine.Option(names = "--model", description = "Model name (overrides config and env)")
    String modelOverride;

    @CommandLine.Option(names = "--cwd", description = "Working directory (default: current dir)")
    String cwdOverride;

    @CommandLine.Option(names = "--choose-folder", description = "Choose the working directory with a folder picker before starting")
    boolean chooseFolder;

    @CommandLine.Option(names = "--client-exit", hidden = true, description = "Exit the Web server once the last connected client disconnects")
    boolean clientExit;

    @CommandLine.Option(names = "--max-steps", defaultValue = "128", description = "Maximum model/tool steps per turn")
    int maxSteps;

    @CommandLine.Option(names = "--max-tokens", description = "Max output tokens (overrides config)")
    Integer maxTokensOverride;

    @CommandLine.Option(names = "--context-window", description = "Context window size in tokens (default: 200000)")
    Integer contextWindowOverride;

    @CommandLine.Option(names = "--strip-thinking", description = "Strip thinking blocks before sending to API (Anthropic: true, DeepSeek: false)")
    boolean stripThinkingOverride;

    @CommandLine.Option(names = "--resume", arity = "0..1", fallbackValue = "__latest__",
            description = "Resume the latest session, or resume a specific session id")
    String resumeTarget;

    @CommandLine.Option(names = "--fork", description = "Fork a session id and resume the fork")
    String forkTarget;

    @CommandLine.Option(names = {"-p", "--print"}, arity = "0..1", fallbackValue = "",
            description = "Run one headless task and exit")
    String printTask;

    @CommandLine.Parameters(arity = "0..1", description = "Headless task text when -p has no value")
    String positionalTask;

    @CommandLine.Option(names = "--mode", description = "Starting mode: plan, readonly, ask, edit, ask-all")
    String modeOverride;

    @CommandLine.Option(names = "--output-format", description = "Headless output format: text or json")
    String outputFormat;

    public static void main(String[] args) {
        System.setProperty("org.jline.terminal.disableDeprecatedProviderWarning", "true");
        int exit = new CommandLine(new AgentCodeCli()).execute(args);
        System.exit(exit);
    }

    @Override
    public Integer call() {
        HeadlessLaunch.Parsed launch = parseLaunch();
        if (launch.usageExitCode() != 0) {
            writeUsageFailure(launch.errorMessage());
            return HeadlessExit.USAGE.code();
        }

        if (launch.headless() && cwdOverride != null && !cwdOverride.isBlank()) {
            Path custom = CanonicalPath.resolve(Path.of(cwdOverride));
            if (!Files.isDirectory(custom)) {
                writeUsageFailure("--cwd 目录不存在：" + custom);
                return HeadlessExit.USAGE.code();
            }
        }

        Path cwd = WorkspacePaths.resolveWorkingDirectory(cwdOverride, chooseFolder);
        ConfigLoader.CliOverrides overrides = new ConfigLoader.CliOverrides(modelOverride,
                maxTokensOverride == null ? 0 : maxTokensOverride,
                contextWindowOverride == null ? 0 : contextWindowOverride,
                stripThinkingOverride);
        if (launch.headless()) {
            return runHeadless(cwd, overrides, launch);
        }
        if (web) {
            if (tui) {
                throw new CommandLine.ParameterException(new CommandLine(this), "--web and --tui cannot be used together");
            }
            WebLauncher.start(cwd, overrides, mock, webPort, clientExit, new CommandLine(this), launch.mode());
            return HeadlessExit.OK.code();
        }

        RuntimeAssembler.AssembledRuntime runtime = RuntimeAssembler.assemble(cwd, overrides, mock);
        if (tui) {
            TuiApp app = new TuiApp(runtime.tools(), runtime.model(), cwd, maxSteps, runtime.config(),
                    runtime.checkpointService(), runtime.promptAssembler(), runtime.repoMapService(),
                    runtime.mcpCatalog());
            app.applySymbolIndexService(runtime.symbolIndexService());
            app.applyMockFlag(mock);
            app.applyStartupMode(launch.mode());
            app.run();
            return HeadlessExit.OK.code();
        }
        runCli(runtime, launch.mode());
        return HeadlessExit.OK.code();
    }

    private HeadlessLaunch.Parsed parseLaunch() {
        boolean printRequested = printTask != null;
        boolean stdinIsTerminal = System.console() != null;
        HeadlessLaunch.Parsed preview = HeadlessLaunch.parse(new HeadlessLaunch.Request(
                printRequested, printTask, positionalTask, tui, web, chooseFolder,
                modeOverride, outputFormat, stdinIsTerminal, ""));
        // 界面冲突、格式错误要立刻退出，不能先去读可能一直不结束的标准输入。
        if (!printRequested || stdinIsTerminal || !isBlank(printTask) || !isBlank(positionalTask)
                || preview.usageExitCode() == 0
                || preview.errorMessage() == null
                || !preview.errorMessage().contains("缺少任务")) {
            return preview;
        }
        try {
            String stdinText = new String(System.in.readAllBytes(), stdinCharset());
            return HeadlessLaunch.parse(new HeadlessLaunch.Request(
                    printRequested, printTask, positionalTask, tui, web, chooseFolder,
                    modeOverride, outputFormat, stdinIsTerminal, stdinText));
        } catch (Exception error) {
            return HeadlessLaunch.Parsed.usage("无法读取标准输入中的任务文本");
        }
    }

    /**
     * 参数错误写到标准错误。已经指定 JSON 时，标准输出仍给一份可解析对象。
     */
    private void writeUsageFailure(String message) {
        String text = message == null ? "" : message;
        if (!text.isBlank()) System.err.println(text);
        if (HeadlessLaunch.OutputFormat.fromWire(outputFormat) != HeadlessLaunch.OutputFormat.JSON) return;
        try {
            var json = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
            json.put("result", text);
            json.put("sessionId", "");
            json.put("isError", true);
            json.putArray("deniedActions");
            json.putArray("tests");
            json.put("skippedDiffReview", false);
            System.out.println(json);
        } catch (Exception ignored) {
            // JSON 写失败时仍保留标准错误和退出码 2。
        }
    }

    /**
     * 运行错误时，若调用方要 JSON，标准输出仍给一份 isError 对象。
     */
    private void writeRuntimeFailureJson(String message) {
        if (HeadlessLaunch.OutputFormat.fromWire(outputFormat) != HeadlessLaunch.OutputFormat.JSON) return;
        try {
            var json = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
            json.put("result", message == null ? "" : message);
            json.put("sessionId", "");
            json.put("isError", true);
            json.putArray("deniedActions");
            json.putArray("tests");
            json.put("skippedDiffReview", false);
            System.out.println(json);
        } catch (Exception ignored) {
            // JSON 写失败时仍保留标准错误和退出码 1。
        }
    }

    private int runHeadless(Path cwd, ConfigLoader.CliOverrides overrides, HeadlessLaunch.Parsed launch) {
        try {
            HeadlessRunner.Outcome outcome = HeadlessRunner.run(
                    cwd, overrides, mock, launch, maxSteps, resumeTarget, forkTarget);
            if (outcome.stderr() != null && !outcome.stderr().isEmpty()) {
                System.err.print(outcome.stderr());
            }
            if (outcome.stdout() != null && !outcome.stdout().isEmpty()) {
                System.out.print(outcome.stdout());
                if (!outcome.stdout().endsWith("\n")) System.out.println();
            }
            return outcome.exitCode();
        } catch (Exception error) {
            String message = error.getMessage() == null ? error.toString() : error.getMessage();
            System.err.println(message);
            writeRuntimeFailureJson(message);
            return HeadlessExit.RUNTIME.code();
        }
    }

    private void runCli(RuntimeAssembler.AssembledRuntime runtime, com.agentcode.mode.AgentMode startupMode) {
        CliSession session = new CliSession(runtime.cwd(), runtime.permissions(), null, runtime.promptAssembler());
        session.cleanupExpiredSessions();
        try {
            session.resumeOrFork(resumeTarget, forkTarget);
        } catch (Exception error) {
            throw new CommandLine.ExecutionException(new CommandLine(this), error.getMessage(), error);
        }

        Path boundWorkspace = session.bindWorkspaceIfNeeded();
        if (startupMode != null) {
            session.mode.switchIdle(startupMode);
            session.persistMode();
        }

        session.config = runtime.config();
        session.model = runtime.model();
        session.tools = runtime.tools();
        session.mockFlag = mock;
        session.maxSteps = maxSteps;
        session.checkpointService = runtime.checkpointService();
        session.repoMapService = runtime.repoMapService();
        session.symbolIndexService = runtime.symbolIndexService();
        session.mcpCatalog = runtime.mcpCatalog();
        session.roleModels = runtime.roleModels();
        session.projectMapService = runtime.projectMapService();
        session.restoreDelivery();
        System.out.println("AgentCode (" + com.agentcode.config.ModelDisplay.modelName(session.config, mock)
                + "). Type /help, /tools, /status, or /exit.");
        try (CliInput cliInput = CliInputs.open()) {
            session.permissionPrompt = new CliPermissionPrompt(cliInput.terminal());
            session.fileReviewPrompt = new ConsoleFileReviewPrompt(cliInput.terminal());
            session.planConfirmPrompt = new ConsolePlanConfirmPrompt(cliInput.terminal());
            session.deliveryConfirmPrompt = new ConsoleDeliveryConfirmPrompt(cliInput.terminal());
            session.secretReadPrompt = new ConsoleSecretReadPrompt(cliInput.terminal());
            session.commandApprovalPrompt = new ConsoleCommandApprovalPrompt(cliInput.terminal());
            session.turnReviewPrompt = new ConsoleTurnReviewPrompt(cliInput.terminal());
            session.permissions = session.permissions.rebind(boundWorkspace, session.permissionPrompt, session.mode,
                    session.commandApprovalPrompt, session.networkGrants);
            session.mode.bindPermissions(session.permissions);
            System.out.println("当前模式：" + session.mode.current().label()
                    + "。可用 /mode 查看五种模式，或用 /mode plan、/mode readonly、/mode ask、/mode edit、/mode ask-all 切换。");
            System.out.println("当前模型：" + com.agentcode.config.ModelDisplay.modelName(session.config, mock));
            System.out.println("当前协议：" + com.agentcode.config.ModelDisplay.protocolName(session.config, mock));
            System.out.println("隔离状态：" + com.agentcode.sandbox.SandboxLabels.current());
            session.testRunStore = new com.agentcode.tool.TestRunStore();
            session.rebuildRuntime();
            while (true) {
                if (session.strategy != null && !session.strategy.noticeForIdle().isBlank()) {
                    System.out.println(session.strategy.noticeForIdle().display());
                }
                String line = cliInput.readLine(cliPrompt(session));
                if (line == null) break;
                String input = line.trim();
                if (input.isBlank()) continue;
                CliCommands.Outcome commandResult = CliCommands.executeWithConfig(
                        input, session, session.tools, session.model, session.config, runtime.cwd(),
                        session.mcpCatalog);
                if (commandResult.result() == CliCommands.Result.EXIT) break;
                if (commandResult.updatedConfig() != null) {
                    applyCliModelSwitch(session, commandResult.updatedConfig());
                    continue;
                }
                if (commandResult.result() == CliCommands.Result.HANDLED) continue;
                runUserTurn(session, input, cliInput);
            }
        } catch (Exception error) {
            throw new CommandLine.ExecutionException(new CommandLine(this), error.getMessage(), error);
        }
    }

    /**
     * 切换模型后重建循环。保存失败时仍保留本次切换，并说明未能写入。
     */
    private static void applyCliModelSwitch(CliSession session, com.agentcode.config.RuntimeConfig updated) {
        session.config = updated;
        session.rebuildRuntime();
        try {
            ConfigLoader.writeUserSettings(updated);
            System.out.println("Saved to " + com.agentcode.config.RuntimeConfig.homeDir().resolve("settings.json"));
        } catch (Exception error) {
            System.out.println("Switched model, but could not save settings: " + error.getMessage());
        }
    }

    static void runUserTurn(CliSession session, String input, CliInput cliInput) throws Exception {
        session.mode.beginTurn();
        if (session.strategy != null) {
            String turnNotice = session.strategy.noticeForUpcomingTurn().display();
            if (!turnNotice.isBlank()) System.out.println(turnNotice);
        }
        com.agentcode.fs.PathRuleService.defaultFor(session.workspace).reload(session.workspace);
        if (session.permissionPrompt != null) session.permissionPrompt.reset();
        if (session.fileReviewPrompt != null) session.fileReviewPrompt.reset();
        if (session.planConfirmPrompt != null) session.planConfirmPrompt.reset();
        if (session.secretReadPrompt != null) session.secretReadPrompt.reset();
        if (session.commandApprovalPrompt != null) session.commandApprovalPrompt.reset();
        session.messages.add(new ChatMessage.UserMessage(input));
        session.pendingUnsavedBeforeTurn = Math.max(0, session.messages.size() - session.savedCount);
        session.consoleStreamedThisTurn = false;
        CliTerminalOutput.beginTurn(cliInput);
        session.turns.prepare();
        cliInput.setInterruptHandler(() -> {
            System.out.println("正在停止");
            if (session.permissionPrompt != null) session.permissionPrompt.cancel();
            if (session.fileReviewPrompt != null) session.fileReviewPrompt.cancel();
            if (session.planConfirmPrompt != null) session.planConfirmPrompt.cancel();
            if (session.secretReadPrompt != null) session.secretReadPrompt.cancel();
            if (session.commandApprovalPrompt != null) session.commandApprovalPrompt.cancel();
            session.turns.cancel();
        });
        boolean printedFailure = false;
        try {
            session.messages = new ArrayList<>(session.turns.runTurn(session.messages));
        } catch (Exception error) {
            if (CliTerminalOutput.flush()) System.out.println();
            // 本轮失败后留在当前会话，打印原因和下一步，不把异常抛回进程入口。
            var failure = com.agentcode.core.TurnFailureText.from(
                    error, session.config == null ? null : session.config.authToken());
            System.out.println(failure.reason());
            System.out.println(failure.nextStep());
            session.messages.add(new ChatMessage.AssistantMessage(failure.display()));
            printedFailure = true;
        } finally {
            if (CliTerminalOutput.flush()) System.out.println();
            CliTerminalOutput.endTurn();
            cliInput.clearInterruptHandler();
            session.mode.endTurn();
            session.persistMode();
        }
        session.save();
        if (!printedFailure && !session.consoleStreamedThisTurn) {
            session.messages.stream()
                    .filter(ChatMessage.AssistantMessage.class::isInstance)
                    .map(ChatMessage.AssistantMessage.class::cast)
                    .reduce((first, second) -> second)
                    .ifPresent(message -> System.out.println(CliTerminalOutput.format(message.content(), cliInput)));
        }
    }

    private static String cliPrompt(CliSession session) {
        String mode = session.mode.current().label();
        if (session.delivery == null) return "[" + mode + "] > ";
        var snapshot = session.delivery.snapshot();
        if (!snapshot.active() && !snapshot.awaitingPathChoice()) return "[" + mode + "] > ";
        String stage = snapshot.awaitingPathChoice() ? "询问路径" : snapshot.stage().label();
        String task = snapshot.taskShortName() == null || snapshot.taskShortName().isBlank()
                ? "交付" : snapshot.taskShortName();
        return "[" + mode + "|" + task + "/" + stage + "] > ";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static Path projectRootForBundledBin(Path current) {
        return WorkspacePaths.projectRootForBundledBin(current);
    }

    public static Charset stdinCharset() {
        return CliCharsets.stdinCharset();
    }
}
