package com.agentcode.permissions;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.ToolAccessPolicy;
import com.agentcode.sandbox.CommandSandbox;
import com.agentcode.sandbox.SandboxStatus;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public class PermissionManager {
  private final Path workspaceRoot;
  private final PermissionStore store;
  private final PermissionPrompt prompt;
  private final ModeController modeController;
  private final CommandApprovalPrompt approvalPrompt;
  private final SessionNetworkGrants networkGrants;
  private final CommandSandbox sandbox;
  private final boolean allowSandboxAutoApprove;
  private final boolean headless;
  private final Set<Path> allowedPaths = new HashSet<>();
  private final Set<Path> deniedPaths = new HashSet<>();
  private final Set<String> deniedCommands = new HashSet<>();
  private final Set<String> allowedCommands = new HashSet<>();
  private final Set<String> deniedCommandRules = new HashSet<>();
  private final Set<String> allowedCommandRules = new HashSet<>();
  private final Set<String> turnAllowedCommands = new HashSet<>();
  private final Set<Path> allowedEdits = new HashSet<>();
  private final Set<Path> deniedEdits = new HashSet<>();
  private final Set<String> allowedEditRules = new HashSet<>();
  private final Set<String> deniedEditRules = new HashSet<>();
  private final Set<Path> turnAllowedEdits = new HashSet<>();
  private boolean allowAllEditsThisTurn;
  private String lastDenialFeedback;

  public PermissionManager(Path workspaceRoot) {
    this(workspaceRoot, new PermissionStore(), new ConsolePermissionPrompt());
  }

  public PermissionManager(Path workspaceRoot, PermissionStore store, PermissionPrompt prompt) {
    this(workspaceRoot, store, prompt, null);
  }

  public PermissionManager(Path workspaceRoot, PermissionStore store, PermissionPrompt prompt,
      ModeController modeController) {
    this(workspaceRoot, store, prompt, modeController, null, null);
  }

  public PermissionManager(Path workspaceRoot, PermissionStore store, PermissionPrompt prompt,
      ModeController modeController, CommandApprovalPrompt approvalPrompt, SessionNetworkGrants networkGrants) {
    this(workspaceRoot, store, prompt, modeController, approvalPrompt, networkGrants, null, false);
  }

  /** 注入沙箱和是否允许沙箱自动放行。交互会话传 true，无头和对外 MCP 传 false。 */
  public PermissionManager(Path workspaceRoot, PermissionStore store, PermissionPrompt prompt,
      ModeController modeController, CommandApprovalPrompt approvalPrompt, SessionNetworkGrants networkGrants,
      CommandSandbox sandbox, boolean allowSandboxAutoApprove) {
    this(workspaceRoot, store, prompt, modeController, approvalPrompt, networkGrants, sandbox, allowSandboxAutoApprove, false);
  }

  /** 完整构造，含无头标记。 */
  public PermissionManager(Path workspaceRoot, PermissionStore store, PermissionPrompt prompt,
      ModeController modeController, CommandApprovalPrompt approvalPrompt, SessionNetworkGrants networkGrants,
      CommandSandbox sandbox, boolean allowSandboxAutoApprove, boolean headless) {
    this.workspaceRoot = CanonicalPath.resolve(workspaceRoot);
    this.store = store;
    this.prompt = prompt;
    this.modeController = modeController;
    this.networkGrants = networkGrants == null ? new SessionNetworkGrants() : networkGrants;
    this.approvalPrompt = approvalPrompt == null
        ? RejectingCommandApprovalPrompt.INSTANCE
        : approvalPrompt;
    this.sandbox = sandbox;
    this.allowSandboxAutoApprove = allowSandboxAutoApprove;
    this.headless = headless;
    this.allowedPaths.add(this.workspaceRoot);
    if (this.modeController != null) this.modeController.bindPermissions(this);
    loadStore();
  }

  /** 无头会话用：标记是否允许沙箱自动放行。改前询问下仍失败关闭。 */
  public PermissionManager withAllowSandboxAutoApprove(boolean allow) {
    return new PermissionManager(workspaceRoot, store, prompt, modeController, approvalPrompt, networkGrants,
        sandbox, allow, headless);
  }

  /** 标记是否为无头或对外 MCP 会话。无头改前询问仍走原有提示策略，保持失败关闭。 */
  public PermissionManager withHeadless(boolean headless) {
    return new PermissionManager(workspaceRoot, store, prompt, modeController, approvalPrompt, networkGrants,
        sandbox, allowSandboxAutoApprove, headless);
  }

  public ModeController modeController() {
    return modeController;
  }

  public SessionNetworkGrants networkGrants() {
    return networkGrants;
  }

  public CommandApprovalPrompt approvalPrompt() {
    return approvalPrompt;
  }

  /** 把同一份持久化权限存储重新绑定到另一个工作区和展示提示，并带走原来的模式控制器。 */
  public PermissionManager rebind(Path workspaceRoot, PermissionPrompt newPrompt) {
    return rebind(workspaceRoot, newPrompt, modeController);
  }

  /** 重绑工作区时显式带上该会话的模式控制器。 */
  public PermissionManager rebind(Path workspaceRoot, PermissionPrompt newPrompt, ModeController mode) {
    return rebind(workspaceRoot, newPrompt, mode, approvalPrompt);
  }

  /**
   * 生产路径换成该会话的合并确认策略。未传入新策略时沿用当前策略。
   * 已允许主机集合始终带走同一份。
   */
  public PermissionManager rebind(Path workspaceRoot, PermissionPrompt newPrompt, ModeController mode,
      CommandApprovalPrompt newApprovalPrompt) {
    return rebind(workspaceRoot, newPrompt, mode, newApprovalPrompt, networkGrants);
  }

  /** 换会话时带上该会话自己的主机授权集合。分叉和恢复不得复用父会话集合。 */
  public PermissionManager rebind(Path workspaceRoot, PermissionPrompt newPrompt, ModeController mode,
      CommandApprovalPrompt newApprovalPrompt, SessionNetworkGrants grants) {
    CommandApprovalPrompt nextApproval = newApprovalPrompt == null ? approvalPrompt : newApprovalPrompt;
    SessionNetworkGrants nextGrants = grants == null ? networkGrants : grants;
    return new PermissionManager(workspaceRoot, store, newPrompt, mode, nextApproval, nextGrants,
        sandbox, allowSandboxAutoApprove, headless);
  }

  public void beginTurn() {
    allowAllEditsThisTurn = false;
    turnAllowedCommands.clear();
    turnAllowedEdits.clear();
    lastDenialFeedback = null;
  }

  public void endTurn() {
    allowAllEditsThisTurn = false;
    turnAllowedCommands.clear();
    turnAllowedEdits.clear();
    lastDenialFeedback = null;
  }

  private final java.util.concurrent.atomic.AtomicLong promptWaitMillis = new java.util.concurrent.atomic.AtomicLong();

  /** 累计等待用户审批的毫秒数，供耗时统计扣除。 */
  public long promptWaitMillis() {
    return promptWaitMillis.get();
  }

  private <T> T timed(java.util.function.Supplier<T> ask) {
    long start = System.currentTimeMillis();
    try {
      return ask.get();
    } finally {
      promptWaitMillis.addAndGet(System.currentTimeMillis() - start);
    }
  }

  public boolean canRead(Path path) {
    Path normalized = normalize(path);
    return !matchesPath(normalized, deniedPaths) && matchesPath(normalized, allowedPaths);
  }

  public boolean canWrite(Path path) {
    return checkWrite(path).allowed();
  }

  /**
   * 按当前模式判定写文件。计划和只读直接拒绝；
   * 改前询问和本轮允许编辑下工作区内路径直接允许，不再逐个询问路径，本轮结束后集中审查 Diff；
   * 全部询问仍逐个问路径。
   */
  public WritePermission checkWrite(Path path) {
    Path normalized = normalize(path);
    AgentMode mode = currentMode();
    if (mode == AgentMode.PLAN || mode == AgentMode.READONLY) {
      return WritePermission.deny(ToolAccessPolicy.denialMessage(mode, "改文件"));
    }
    if (matchesPath(normalized, deniedEdits) || matchesToolRule("Edit", workspaceRelative(normalized), deniedEditRules)) {
      return WritePermission.deny("Write path is not allowed: " + normalized);
    }
    if (mode == AgentMode.EDIT_TURN
        || allowAllEditsThisTurn
        || matchesPath(normalized, turnAllowedEdits)
        || matchesPath(normalized, allowedEdits)
        || matchesToolRule("Edit", workspaceRelative(normalized), allowedEditRules)) {
      return WritePermission.allow();
    }
    // 改前询问下工作区内可写路径直接允许，不再逐个问路径。本轮结束后由 TurnReviewService 集中审查。
    // 无头和对外 MCP 仍走原有提示策略，保持失败关闭。
    if (mode == AgentMode.ASK && !headless) {
      if (!canRead(normalized)) {
        return WritePermission.deny("Write path is not allowed: " + normalized);
      }
      return WritePermission.allow();
    }
    if (!canRead(normalized)) {
      return WritePermission.deny("Write path is not allowed: " + normalized);
    }
    PermissionResponse response = timed(() -> prompt.askDetailed(new PermissionRequest(
        PermissionKind.EDIT,
        "Allow edit to " + normalized + "?",
        normalized.toString(),
        List.of(PermissionDecision.ALLOW_ONCE, PermissionDecision.ALLOW_ALWAYS, PermissionDecision.ALLOW_TURN,
            PermissionDecision.ALLOW_ALL_TURN,
            PermissionDecision.DENY_ONCE, PermissionDecision.DENY_ALWAYS, PermissionDecision.DENY_WITH_FEEDBACK))));
    PermissionDecision decision = response.decision();
    rememberFeedback(response);
    applyEditDecision(normalized, decision);
    boolean allowed = decision == PermissionDecision.ALLOW_ONCE || decision == PermissionDecision.ALLOW_ALWAYS
        || decision == PermissionDecision.ALLOW_TURN || decision == PermissionDecision.ALLOW_ALL_TURN;
    if (allowed) return WritePermission.allow();
    // 反馈留给调用方通过 formatLastDenialFeedback 取走，这里不能提前消费。
    return WritePermission.deny("Write path is not allowed: " + normalized);
  }

  /**
   * 只读判断当前命令是否已有保存的允许规则。不询问、不改本轮状态。
   * 对外 MCP 必须先走这里，不能进入 {@link #authorizeCommand} 的非高风险直接执行分支。
   */
  public boolean hasSavedCommandAllow(String command, List<String> args) {
    String signature = String.join(" ", prepend(command, args));
    return allowedCommands.contains(signature)
        || matchesToolRule("Bash", signature, allowedCommandRules);
  }

  /**
   * 只判断模式是否允许、命令是否已被记住拒绝。
   * 真正的命令确认、网络授权和外部路径授权走 {@link #authorizeCommand}。
   */
  public boolean canRun(String command, List<String> args) {
    AgentMode mode = currentMode();
    if (mode == AgentMode.PLAN || mode == AgentMode.READONLY) {
      return false;
    }
    String signature = String.join(" ", prepend(command, args));
    return !(deniedCommands.contains(signature) || matchesToolRule("Bash", signature, deniedCommandRules));
  }

  /** 组装合并确认。命令审批、网络和外部路径一次问完。 */
  public CommandAuthorization authorizeCommand(String command, List<String> args) {
    return authorizeCommand(command, args, true, List.of(), List.of());
  }

  public CommandAuthorization authorizeCommand(String command, List<String> args,
      boolean considerCommandApproval, List<String> retryHosts, List<Path> retryOutsidePaths) {
    if (!canRun(command, args)) {
      AgentMode mode = currentMode();
      if (mode == AgentMode.PLAN) return CommandAuthorization.deny("计划模式下不能运行命令。");
      if (mode == AgentMode.READONLY) return CommandAuthorization.deny("只读模式下不能运行命令。");
      return CommandAuthorization.deny("Command requires approval: " + String.join(" ", prepend(command, args)));
    }
    String signature = String.join(" ", prepend(command, args));
    String highStakes = classifyHighStakesCommand(command, args);
    boolean rememberedAllow = turnAllowedCommands.contains(signature)
        || allowedCommands.contains(signature)
        || matchesToolRule("Bash", signature, allowedCommandRules);
    // 已隔离且沙箱能关住的非高后果、非联网、无外部路径命令直接放行，不弹合并确认。
    if (considerCommandApproval && !rememberedAllow && canSandboxAutoApprove(command, args, highStakes)) {
      return CommandAuthorization.allow(false, List.of());
    }
    boolean needsCommandApproval = considerCommandApproval
        && !rememberedAllow
        && (highStakes != null || currentMode() == AgentMode.ASK_ALL);
    List<String> parsedHosts = retryHosts != null && !retryHosts.isEmpty()
        ? retryHosts.stream().filter(host -> host != null && !host.isBlank()).toList()
        : KnownNetworkCommands.hosts(command, args);
    List<String> pendingHosts = pendingNetworkHosts(command, args, retryHosts);
    boolean unparsedNetwork = retryHosts != null && !retryHosts.isEmpty()
        ? retryHosts.stream().anyMatch(host -> host == null || host.isBlank())
        : KnownNetworkCommands.needsNetwork(command, args) && parsedHosts.isEmpty();
    boolean needsNetwork = unparsedNetwork || !pendingHosts.isEmpty();
    List<Path> pendingOutside = pendingOutsidePaths(args, retryOutsidePaths);
    if (!needsCommandApproval && !needsNetwork && pendingOutside.isEmpty()) {
      boolean allowNetwork = KnownNetworkCommands.needsNetwork(command, args)
          && pendingNetworkHosts(command, args, List.of()).isEmpty()
          && KnownNetworkCommands.hosts(command, args).stream().allMatch(networkGrants::isAllowed);
      if (KnownNetworkCommands.needsNetwork(command, args) && KnownNetworkCommands.hosts(command, args).isEmpty()) {
        allowNetwork = false;
      }
      return CommandAuthorization.allow(allowNetwork || alreadyGrantedUnparsed(command, args), pendingOutside);
    }
    List<CommandRemember> rememberChoices = needsCommandApproval
        ? List.of(CommandRemember.NONE, CommandRemember.TURN, CommandRemember.ALWAYS)
        : List.of();
    CommandApprovalDecision decision = timed(() -> approvalPrompt.approve(new CommandApprovalRequest(
        signature, needsCommandApproval, highStakes, needsNetwork, pendingHosts, pendingOutside,
        needsCommandApproval, rememberChoices)));
    if (decision == null || !decision.commandAllowed()) {
      String reason = highStakes == null ? signature : highStakes;
      return CommandAuthorization.deny("Command requires approval: " + reason);
    }
    applyCommandRemember(signature, decision.remember());
    for (String host : decision.allowedNetworkHosts()) {
      if (host == null || host.isBlank()) continue;
      boolean requested = pendingHosts.stream().anyMatch(pending -> pending.equalsIgnoreCase(host));
      if (requested) networkGrants.allow(host);
    }
    boolean hostsAllowed = pendingHosts.stream().allMatch(host ->
        decision.allowedNetworkHosts().contains(host) || networkGrants.isAllowed(host));
    boolean networkAllowed = !needsNetwork
        || (unparsedNetwork && decision.allowUnparsedNetwork())
        || (!unparsedNetwork && hostsAllowed);
    if (needsNetwork && !networkAllowed) {
      List<String> remaining = pendingHosts.stream().filter(host -> !networkGrants.isAllowed(host)).toList();
      String detail = remaining.isEmpty() ? "" : "：" + String.join(", ", remaining);
      return CommandAuthorization.deny("网络尚未授权" + detail + "，命令未执行。");
    }
    List<Path> allowedOutside = new ArrayList<>();
    for (Path path : pendingOutside) {
      if (decision.allowedOutsidePaths().stream().anyMatch(allowed -> CanonicalPath.resolve(allowed).equals(path))) {
        allowedOutside.add(path);
      }
    }
    if (!pendingOutside.isEmpty() && allowedOutside.size() != pendingOutside.size()) {
      return CommandAuthorization.deny("工作区外路径尚未授权，命令未执行。");
    }
    return CommandAuthorization.allow(needsNetwork && networkAllowed || alreadyGranted(command, args), allowedOutside);
  }

  /** 按记住范围写回本轮或持久允许。 */
  private void applyCommandRemember(String signature, CommandRemember remember) {
    if (remember == null) return;
    switch (remember) {
      case TURN -> turnAllowedCommands.add(signature);
      case ALWAYS -> {
        allowedCommands.add(signature);
        persist();
      }
      default -> {
      }
    }
  }

  /**
   * 已隔离且沙箱能关住、又不是高后果、不是已知联网、没有外部路径的命令可以直接放行。
   * 只在交互会话（{@code allowSandboxAutoApprove} 为真）和改前询问或本轮允许编辑下生效。
   */
  private boolean canSandboxAutoApprove(String command, List<String> args, String highStakes) {
    if (!allowSandboxAutoApprove || sandbox == null) return false;
    SandboxStatus status = sandbox.status();
    if (status == null || !status.isolated()) return false;
    AgentMode mode = currentMode();
    if (mode != AgentMode.ASK && mode != AgentMode.EDIT_TURN) return false;
    if (highStakes != null) return false;
    if (KnownNetworkCommands.needsNetwork(command, args)) return false;
    return pendingOutsidePaths(args, List.of()).isEmpty();
  }

  void rememberCommandDecision(String signature, PermissionResponse response) {
    rememberFeedback(response);
    applyCommandDecision(signature, response.decision());
  }

  public String classifyDangerousCommand(String command, List<String> args) {
    String highStakes = classifyHighStakesCommand(command, args);
    if (highStakes != null) return highStakes;
    String canonical = canonicalCommand(command);
    // 运行时解释器仍按危险命令展示，但 authorizeCommand 用 classifyHighStakesCommand 决定是否询问
    if (List.of("node", "python", "python3", "bash", "sh", "cmd", "pwsh", "powershell").contains(canonical)) {
      return command + " can execute arbitrary local code";
    }
    return null;
  }

  /**
   * 高后果命令：删除、提权、关机、容器和集群控制、Git 破坏性操作、包发布。
   * 运行时解释器（sh/bash/node/python 等）不算高后果，已隔离时可在沙箱中直接跑。
   */
  public String classifyHighStakesCommand(String command, List<String> args) {
    String canonical = canonicalCommand(command);
    // 破坏性文件操作
    if (List.of("rm", "rmdir", "del").contains(canonical)) return command + " can delete files";
    if (List.of("chmod", "chown", "chgrp").contains(canonical)) return command + " can change file permissions/ownership";
    if ("dd".equals(canonical)) return "dd can overwrite raw devices";
    // 权限提升
    if (List.of("sudo", "su").contains(canonical)) return command + " can escalate privileges";
    // 进程控制
    if (List.of("kill", "pkill", "taskkill").contains(canonical)) return command + " can terminate processes";
    // 系统控制
    if (List.of("shutdown", "reboot", "halt", "poweroff").contains(canonical)) return command + " can shut down the system";
    if (List.of("systemctl", "service", "launchctl").contains(canonical)) return command + " can control system services";
    if ("crontab".equals(canonical)) return "crontab can schedule persistent tasks";
    // 网络访问 / 数据外传
    if (List.of("curl", "wget").contains(canonical)) return command + " can transfer data to/from network";
    if (List.of("nc", "ncat", "netcat").contains(canonical)) return command + " can open arbitrary network connections";
    if (List.of("scp", "rsync", "sftp", "ftp").contains(canonical)) return command + " can transfer files over network";
    // 容器 / 编排
    if ("docker".equals(canonical)) return "docker can affect container state on host";
    if ("kubectl".equals(canonical)) return "kubectl can affect Kubernetes cluster state";
    // Git 相关命令
    if ("git".equals(canonical)) {
      if (args.contains("reset") && args.contains("--hard")) return "git reset --hard can discard local changes";
      if (args.contains("clean")) return "git clean can delete untracked files";
      if (args.contains("checkout") && args.contains("--")) return "git checkout -- can overwrite files";
      if (args.contains("restore") && args.stream().anyMatch(arg -> arg.startsWith("--source"))) return "git restore --source can overwrite files";
      if (args.contains("push") && args.stream().anyMatch(arg -> arg.equals("--force") || arg.equals("-f"))) return "git push --force rewrites remote history";
    }
    // 包管理器 / 镜像源
    if ("npm".equals(canonical) && args.contains("publish")) return "npm publish affects a registry";
    return null;
  }

  public String summary() {
    return "workspace=" + workspaceRoot + ", allowedCommands=" + allowedCommands.size()
        + ", allowedEdits=" + allowedEdits.size();
  }

  public String describePermissions() {
    PermissionStore.Data data = store.read();
    return "permissions=" + CanonicalPath.resolve(store.path())
        + "\nworkspace=" + workspaceRoot
        + "\nallowedDirectoryPrefixes=" + data.allowedDirectoryPrefixes.size()
        + "\ndeniedDirectoryPrefixes=" + data.deniedDirectoryPrefixes.size()
        + "\nallowedCommandPatterns=" + data.allowedCommandPatterns.size()
        + "\ndeniedCommandPatterns=" + data.deniedCommandPatterns.size()
        + "\nallowedEditPatterns=" + data.allowedEditPatterns.size()
        + "\ndeniedEditPatterns=" + data.deniedEditPatterns.size()
        + "\nturnAllowedCommands=" + turnAllowedCommands.size()
        + "\nturnAllowedEdits=" + turnAllowedEdits.size()
        + "\nallowAllEditsThisTurn=" + allowAllEditsThisTurn
        + (modeController == null ? "" : "\nmode=" + modeController.current().label());
  }

  public String consumeLastDenialFeedback() {
    String feedback = lastDenialFeedback;
    lastDenialFeedback = null;
    return feedback;
  }

  public String formatLastDenialFeedback() {
    String feedback = consumeLastDenialFeedback();
    return feedback == null || feedback.isBlank() ? "" : "\nUser feedback: " + feedback.trim();
  }

  private void rememberFeedback(PermissionResponse response) {
    if (response.decision() == PermissionDecision.DENY_WITH_FEEDBACK) {
      lastDenialFeedback = response.feedback();
    }
  }

  private void loadStore() {
    PermissionStore.Data data = store.read();
    data.allowedDirectoryPrefixes.stream().map(Path::of).map(this::normalize).forEach(allowedPaths::add);
    data.deniedDirectoryPrefixes.stream().map(Path::of).map(this::normalize).forEach(deniedPaths::add);
    splitCommandPatterns(data.allowedCommandPatterns, allowedCommands, allowedCommandRules);
    splitCommandPatterns(data.deniedCommandPatterns, deniedCommands, deniedCommandRules);
    splitPathPatterns(data.allowedEditPatterns, allowedEdits, allowedEditRules);
    splitPathPatterns(data.deniedEditPatterns, deniedEdits, deniedEditRules);
  }

  private void persist() {
    PermissionStore.Data data = new PermissionStore.Data();
    allowedPaths.stream().map(Path::toString).forEach(data.allowedDirectoryPrefixes::add);
    deniedPaths.stream().map(Path::toString).forEach(data.deniedDirectoryPrefixes::add);
    data.allowedCommandPatterns.addAll(allowedCommands);
    data.allowedCommandPatterns.addAll(allowedCommandRules);
    data.deniedCommandPatterns.addAll(deniedCommands);
    data.deniedCommandPatterns.addAll(deniedCommandRules);
    allowedEdits.stream().map(Path::toString).forEach(data.allowedEditPatterns::add);
    data.allowedEditPatterns.addAll(allowedEditRules);
    deniedEdits.stream().map(Path::toString).forEach(data.deniedEditPatterns::add);
    data.deniedEditPatterns.addAll(deniedEditRules);
    store.write(data);
  }

  private void applyCommandDecision(String signature, PermissionDecision decision) {
    switch (decision) {
      case ALLOW_ALWAYS -> {
        allowedCommands.add(signature);
        persist();
      }
      case ALLOW_TURN -> turnAllowedCommands.add(signature);
      case DENY_ALWAYS -> {
        deniedCommands.add(signature);
        persist();
      }
      default -> {
      }
    }
  }

  private void applyEditDecision(Path path, PermissionDecision decision) {
    switch (decision) {
      case ALLOW_ALWAYS -> {
        allowedEdits.add(path);
        persist();
      }
      case ALLOW_TURN -> turnAllowedEdits.add(path);
      case ALLOW_ALL_TURN -> {
        allowAllEditsThisTurn = true;
        if (modeController != null) modeController.allowAllEditsThisTurn();
      }
      case DENY_ALWAYS -> {
        deniedEdits.add(path);
        persist();
      }
      default -> {
      }
    }
  }

  private AgentMode currentMode() {
    return modeController == null ? null : modeController.current();
  }

  private List<String> pendingNetworkHosts(String command, List<String> args, List<String> retryHosts) {
    List<String> source = retryHosts != null && !retryHosts.isEmpty()
        ? retryHosts
        : KnownNetworkCommands.hosts(command, args);
    List<String> pending = new ArrayList<>();
    for (String host : source) {
      if (host == null || host.isBlank()) continue;
      if (!networkGrants.isAllowed(host)) pending.add(host);
    }
    return pending;
  }

  private boolean alreadyGranted(String command, List<String> args) {
    if (!KnownNetworkCommands.needsNetwork(command, args)) return false;
    List<String> hosts = KnownNetworkCommands.hosts(command, args);
    return !hosts.isEmpty() && hosts.stream().allMatch(networkGrants::isAllowed);
  }

  private boolean alreadyGrantedUnparsed(String command, List<String> args) {
    return alreadyGranted(command, args);
  }

  private List<Path> pendingOutsidePaths(List<String> args, List<Path> retryOutsidePaths) {
    List<Path> source = new ArrayList<>();
    if (retryOutsidePaths != null && !retryOutsidePaths.isEmpty()) {
      source.addAll(retryOutsidePaths);
    } else if (args != null) {
      for (String arg : args) {
        Path path = outsidePath(arg);
        if (path != null) source.add(path);
      }
    }
    List<Path> pending = new ArrayList<>();
    for (Path path : source) {
      Path normalized = CanonicalPath.resolve(path);
      if (!normalized.startsWith(workspaceRoot) && !pending.contains(normalized)) {
        pending.add(normalized);
      }
    }
    return pending;
  }

  private Path outsidePath(String arg) {
    if (arg == null || arg.isBlank() || arg.startsWith("-")) return null;
    // classpath 一类用冒号拼接的参数不是单个外部路径。
    if (arg.contains(":")) return null;
    Path path = Path.of(arg);
    if (!path.isAbsolute() && !arg.startsWith("~")) return null;
    if (arg.startsWith("~")) {
      path = Path.of(System.getProperty("user.home"), arg.substring(1).replaceFirst("^/", ""));
    }
    Path normalized = CanonicalPath.resolve(path);
    return normalized.startsWith(workspaceRoot) ? null : normalized;
  }

  private Path normalize(Path path) {
    return CanonicalPath.resolve(path);
  }

  private boolean matchesPath(Path normalized, Set<Path> roots) {
    return roots.stream().anyMatch(normalized::startsWith);
  }

  private String workspaceRelative(Path normalized) {
    Path absolute = CanonicalPath.resolve(normalized);
    if (absolute.startsWith(workspaceRoot)) {
      return workspaceRoot.relativize(absolute).toString().replace('\\', '/');
    }
    return absolute.toString().replace('\\', '/');
  }

  private void splitCommandPatterns(Set<String> raw, Set<String> exact, Set<String> rules) {
    for (String pattern : raw) {
      if (isRulePattern(pattern) || hasWildcard(pattern)) {
        rules.add(pattern);
      } else {
        exact.add(pattern);
      }
    }
  }

  private void splitPathPatterns(Set<String> raw, Set<Path> exact, Set<String> rules) {
    for (String pattern : raw) {
      if (isRulePattern(pattern) || hasWildcard(pattern)) {
        rules.add(pattern);
      } else {
        exact.add(normalize(Path.of(pattern)));
      }
    }
  }

  private static boolean matchesToolRule(String defaultToolName, String value, Set<String> rules) {
    String normalizedValue = value.replace('\\', '/');
    for (String rule : rules) {
      Rule parsed = parseRule(rule, defaultToolName);
      if (!toolNameMatches(defaultToolName, parsed.toolName()) || !globMatches(parsed.specifier(), normalizedValue)) {
        continue;
      }
      return true;
    }
    return false;
  }

  private static Rule parseRule(String raw, String defaultToolName) {
    String trimmed = raw == null ? "" : raw.trim();
    int open = trimmed.lastIndexOf('(');
    if (open > 0 && trimmed.endsWith(")")) {
      return new Rule(trimmed.substring(0, open), trimmed.substring(open + 1, trimmed.length() - 1));
    }
    return new Rule(defaultToolName, trimmed);
  }

  private static boolean toolNameMatches(String actual, String expected) {
    if (expected == null || expected.isBlank() || "*".equals(expected)) return true;
    if (expected.equalsIgnoreCase(actual)) return true;
    if (actual.equalsIgnoreCase("Bash")) {
      return expected.equalsIgnoreCase("Command")
          || expected.equalsIgnoreCase("RunCommand")
          || expected.equalsIgnoreCase("run_command");
    }
    if (actual.equalsIgnoreCase("Edit")) {
      return expected.equalsIgnoreCase("Write")
          || expected.equalsIgnoreCase("Modify")
          || expected.equalsIgnoreCase("write_file")
          || expected.equalsIgnoreCase("modify_file")
          || expected.equalsIgnoreCase("edit_file");
    }
    return false;
  }

  private static boolean globMatches(String glob, String value) {
    if (glob == null || glob.isBlank()) return false;
    return Pattern.compile(globToRegex(glob.replace('\\', '/'))).matcher(value).matches();
  }

  private static String globToRegex(String glob) {
    StringBuilder regex = new StringBuilder("^");
    for (int i = 0; i < glob.length(); i++) {
      char ch = glob.charAt(i);
      if (ch == '*') {
        regex.append(".*");
      } else if (ch == '?') {
        regex.append('.');
      } else if (".[]{}()+-^$|".indexOf(ch) >= 0) {
        regex.append('\\').append(ch);
      } else {
        regex.append(ch);
      }
    }
    return regex.append('$').toString();
  }

  private static boolean isRulePattern(String pattern) {
    String trimmed = pattern == null ? "" : pattern.trim();
    int open = trimmed.indexOf('(');
    return open > 0 && trimmed.endsWith(")");
  }

  private static boolean hasWildcard(String pattern) {
    return pattern != null && (pattern.indexOf('*') >= 0 || pattern.indexOf('?') >= 0);
  }

  private static String canonicalCommand(String command) {
    String normalized = command == null ? "" : command.trim().replace('\\', '/');
    int slash = normalized.lastIndexOf('/');
    String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
    String lower = base.toLowerCase();
    for (String suffix : List.of(".exe", ".cmd", ".bat", ".com", ".ps1")) {
      if (lower.endsWith(suffix) && lower.length() > suffix.length()) {
        return lower.substring(0, lower.length() - suffix.length());
      }
    }
    return lower;
  }

  private record Rule(String toolName, String specifier) {
  }

  private static List<String> prepend(String command, List<String> args) {
    java.util.ArrayList<String> values = new java.util.ArrayList<>();
    values.add(command);
    values.addAll(args);
    return values;
  }
}
