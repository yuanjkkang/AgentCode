package com.agentcode.delivery;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.model.ModelRole;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一个会话里的交付状态机。循环、命令和确认界面共用这一份。
 *
 * <p>正式稿只能由用户确认产生。口头声明不能跳过产品设计或技术设计确认。
 */
public final class DeliveryController {
  private static final Pattern MD_PATH = Pattern.compile("([\\w./\\-\\u4e00-\\u9fff]+\\.md)");
  private final Path cwd;
  private DeliverySessionState state = DeliverySessionState.idle();
  private final Map<DeliveryStage, DeliveryDocStatus> official = new EnumMap<>(DeliveryStage.class);
  private boolean allowingOfficialWrite;
  private Runnable persistHook = () -> {};

  public DeliveryController(Path cwd) {
    this.cwd = cwd;
  }

  public synchronized DeliverySessionState snapshot() {
    return state;
  }

  public synchronized void setPersistHook(Runnable persistHook) {
    this.persistHook = persistHook == null ? () -> {} : persistHook;
  }

  public synchronized void restore(DeliverySessionState restored) {
    this.state = restored == null ? DeliverySessionState.idle() : restored;
    official.clear();
    if (state.productDesignOfficial()) official.put(DeliveryStage.PRODUCT_DESIGN, DeliveryDocStatus.OFFICIAL);
    if (state.technicalDesignOfficial()) official.put(DeliveryStage.TECHNICAL_DESIGN, DeliveryDocStatus.OFFICIAL);
    if (state.active() && state.docStatus() == DeliveryDocStatus.OFFICIAL && state.stage().documentStage()) {
      official.put(state.stage(), DeliveryDocStatus.OFFICIAL);
    }
  }

  public synchronized boolean allowingOfficialWrite() {
    return allowingOfficialWrite;
  }

  public synchronized boolean isOfficial(DeliveryStage stage) {
    if (stage == DeliveryStage.PRODUCT_DESIGN && state.productDesignOfficial()) return true;
    if (stage == DeliveryStage.TECHNICAL_DESIGN && state.technicalDesignOfficial()) return true;
    return official.get(stage) == DeliveryDocStatus.OFFICIAL;
  }

  /** 每轮开始时根据用户输入更新路径和阶段。返回非空表示本轮应停止并展示该说明。 */
  public synchronized String beginTurn(String userText, boolean headless) {
    DeliveryPath path = DeliveryPathClassifier.classify(
        userText, state.active(), state.awaitingPathChoice());
    if (path == DeliveryPath.EXIT) {
      exit();
      return null;
    }
    if (path == DeliveryPath.ASK_PATH) {
      String pending = state.pendingGoalText().isBlank() ? safe(userText) : state.pendingGoalText();
      state = copyFlags(state, false, state.goalText(), pending, state.taskShortName(), state.stage(),
          state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
          state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(), state.shouldFixCount(),
          state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
          state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
          DeliveryPath.ASK_PATH, true, state.awaitingResumeChoice(), state.mapReady());
      persist();
      if (headless) return DeliveryConfirmNotes.headlessStop();
      return null;
    }
    if (path == DeliveryPath.DAILY && state.awaitingPathChoice()) {
      state = DeliverySessionState.idle();
      persist();
      return null;
    }
    if (path == DeliveryPath.ENTER) {
      String goal = DeliveryPathClassifier.extractGoal(userText);
      if (goal.isBlank()) goal = state.pendingGoalText();
      if (goal.isBlank()) {
        state = copyFlags(state, false, "", "", "", DeliveryStage.READ, DeliveryDocStatus.NONE, "", "",
            true, false, List.of(), false, 0, 0, false, List.of(), false,
            state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
            DeliveryPath.ASK_PATH, true, false, false);
        persist();
        return headless ? DeliveryConfirmNotes.headlessStop() : "请给出本次交付目标。";
      }
      if (state.hasUnclosedExit() && !state.awaitingResumeChoice()) {
        state = copyFlags(state, false, goal, "", state.taskShortName(), state.stage(),
            state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
            state.baselinePaths(), state.baselineConfirmed(), 0, 0, false, List.of(), false,
            state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
            DeliveryPath.ENTER, false, true, false);
        persist();
        return headless ? DeliveryConfirmNotes.headlessStop() : null;
      }
      if (state.active()) {
        return "当前会话已有进行中的交付。请先收口或退出当前交付。";
      }
      enter(goal);
      noteBaselinePaths(userText);
      persist();
      return null;
    }
    if (state.active()) {
      noteBaselinePaths(userText);
      maybeLeaveRead(userText);
      state = withTurnPath(state, DeliveryPath.CONTINUE);
      persist();
    } else {
      state = withTurnPath(state, DeliveryPath.DAILY);
    }
    return null;
  }

  public synchronized void markMapReady() {
    if (!state.active()) return;
    state = copyFlags(state, true, state.goalText(), state.pendingGoalText(), state.taskShortName(), state.stage(),
        state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(), state.shouldFixCount(),
        state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), state.awaitingPathChoice(), state.awaitingResumeChoice(), true);
    maybeLeaveRead(state.goalText());
    persist();
  }

  public synchronized String recordReview(int mustFix, int shouldFix) {
    if (!state.active() || !state.stage().documentStage()) {
      return "当前不在文档阶段，不能记录评审。";
    }
    state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), state.stage(),
        DeliveryDocStatus.DRAFT, state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), Math.max(0, mustFix), Math.max(0, shouldFix),
        true, state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), false, false, true);
    persist();
    return "已记录评审：必须改 " + state.mustFixCount() + "，应该改 " + state.shouldFixCount() + "。";
  }

  public synchronized String presentDocument() {
    if (!state.active() || !state.stage().documentStage()) return "当前不在文档阶段，不能提交确认。";
    Path doc = Path.of(state.currentDocPath());
    if (!Files.isRegularFile(doc)) return "当前阶段文档还不存在。请先写出文档。";
    try {
      if (Files.readString(doc).isBlank()) return "当前阶段文档是空的。请先写出文档。";
    } catch (Exception error) {
      return "无法读取当前阶段文档。";
    }
    if (!state.reviewRecorded()) return "还没有评审记录。请先自检并记录必须改、应该改。";
    if (state.mustFixCount() > 0 || state.shouldFixCount() > 0) {
      return "必须改或应该改尚未清零。必须改 " + state.mustFixCount() + "，应该改 " + state.shouldFixCount() + "。";
    }
    state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), state.stage(),
        DeliveryDocStatus.PENDING_CONFIRM, state.currentDocPath(), state.docRoot(),
        state.skipMrd(), state.combinedPrd(), state.baselinePaths(), state.baselineConfirmed(),
        0, 0, true, state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), false, false, true);
    persist();
    return "文档已提交确认。";
  }

  public synchronized String applyConfirm(DeliveryConfirmChoice choice) {
    if (choice == null) choice = DeliveryConfirmChoice.STOP;
    if (state.awaitingResumeChoice()) {
      if (choice == DeliveryConfirmChoice.RESUME) {
        resumeLast();
        persist();
        return "已继续上次交付。";
      }
      if (choice == DeliveryConfirmChoice.NEW_TASK || choice == DeliveryConfirmChoice.ENTER) {
        String goal = state.goalText();
        clearLastExited();
        enter(goal);
        persist();
        return "已开始新任务。";
      }
      return "先停在这里。再次进入时可选择继续上次交付或开始新任务。";
    }
    if (state.awaitingPathChoice() || state.turnPath() == DeliveryPath.ASK_PATH) {
      if (choice == DeliveryConfirmChoice.ENTER) {
        String result = beginTurn("进入交付", false);
        return result == null || result.isBlank() ? "已进入交付路径。" : result;
      }
      if (choice == DeliveryConfirmChoice.DAILY) {
        beginTurn("按日常处理", false);
        return "已按日常处理。本轮不改业务代码。";
      }
      return "先停在这里。请选择进入交付，或按日常处理。";
    }
    if (state.stage() == DeliveryStage.ACCEPT) {
      if (choice == DeliveryConfirmChoice.REVISE) {
        return "继续处理验收。交付保持未完成。";
      }
      return closeIfConfirmed(choice);
    }
    if (state.docStatus() != DeliveryDocStatus.PENDING_CONFIRM) {
      return "当前没有待确认文档。";
    }
    if (choice == DeliveryConfirmChoice.REVISE) {
      state = withDocStatus(state, DeliveryDocStatus.DRAFT);
      persist();
      return "继续修改当前阶段文档。";
    }
    if (choice != DeliveryConfirmChoice.CONFIRM) {
      return "先停在这里。文档保持待确认。";
    }
    markOfficialFile();
    official.put(state.stage(), DeliveryDocStatus.OFFICIAL);
    boolean productOfficial = state.productDesignOfficial() || state.stage() == DeliveryStage.PRODUCT_DESIGN;
    boolean techOfficial = state.technicalDesignOfficial() || state.stage() == DeliveryStage.TECHNICAL_DESIGN;
    state = withOfficialFlags(state, productOfficial, techOfficial);
    advanceAfterOfficial();
    persist();
    return "已标成正式稿，进入" + state.stage().label() + "。";
  }

  public synchronized String confirmBaseline(DeliveryConfirmChoice choice, List<String> paths) {
    if (!state.active() || state.stage() != DeliveryStage.READ) return "当前不在阅读阶段，不能确认基线。";
    if (choice != DeliveryConfirmChoice.CONFIRM_BASELINE && choice != DeliveryConfirmChoice.CONFIRM) {
      return "先停在阅读。确认基线前不进入后续阶段。";
    }
    List<String> baseline = paths == null ? state.baselinePaths() : List.copyOf(paths);
    if (baseline.isEmpty()) return "还没有指出已有正式稿路径。请先给出基线文档路径。";
    markBaselineOfficial(baseline);
    state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), state.stage(),
        state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        baseline, true, 0, 0, false, List.of(), false,
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), false, false, true);
    maybeLeaveRead(state.goalText());
    persist();
    return "已确认基线，进入" + state.stage().label() + "。";
  }

  public synchronized String recordAcceptance(List<AcceptanceItem> items) {
    if (state.stage() != DeliveryStage.ACCEPT) return "当前不在验收阶段。";
    boolean failed = items != null && items.stream().anyMatch(AcceptanceItem::failed);
    state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), state.stage(),
        state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(), state.shouldFixCount(),
        state.reviewRecorded(), items == null ? List.of() : items, failed,
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), false, false, true);
    persist();
    return failed ? "验收存在失败场景，交付保持未完成。" : "验收清单已记录，等待确认收口。";
  }

  public synchronized String closeIfConfirmed(DeliveryConfirmChoice choice) {
    if (state.stage() != DeliveryStage.ACCEPT) return "当前不在验收阶段。";
    if (state.hasFailedAcceptance()) return "存在失败场景，不能把本次交付标成完成。";
    if (choice != DeliveryConfirmChoice.CLOSE && choice != DeliveryConfirmChoice.CONFIRM) {
      return "先停在这里。验收尚未收口。";
    }
    state = copyFlags(state, false, state.goalText(), "", state.taskShortName(), DeliveryStage.CLOSED,
        DeliveryDocStatus.OFFICIAL, state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), 0, 0, false, state.acceptanceItems(), false,
        "", "", null, DeliveryPath.DAILY, false, false, true);
    persist();
    return "本次交付已收口。";
  }

  /**
   * 实现完成后，仅当两份设计都是正式稿、回复包含固定句、且验证未失败时进入验收。
   * 解析不到验收场景时留在实现阶段。
   */
  public synchronized String tryEnterAccept(String assistantText, boolean verificationFailed) {
    if (state.stage() != DeliveryStage.IMPLEMENT) return null;
    if (assistantText == null || !assistantText.contains("实现完成，进入验收")) return null;
    if (verificationFailed) return "验证失败，仍停在实现阶段。请先修复后再进入验收。";
    if (!isOfficial(DeliveryStage.PRODUCT_DESIGN) || !isOfficial(DeliveryStage.TECHNICAL_DESIGN)) {
      return "产品设计或技术设计还不是正式稿，不能进入验收。";
    }
    Path product = Path.of(state.docRoot()).resolve("product-design.md");
    if (state.baselinePaths().stream().anyMatch(path -> path.endsWith("product-design.md"))) {
      product = Path.of(state.baselinePaths().stream()
          .filter(path -> path.endsWith("product-design.md")).findFirst().orElse(product.toString()));
    }
    try {
      List<AcceptanceItem> items = AcceptanceParser.parse(Files.readString(product));
      if (items.isEmpty()) {
        return "无法从产品设计读出验收场景。请补全产品设计并重新确认。";
      }
      Path accept = Path.of(state.docRoot()).resolve("acceptance.md");
      state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), DeliveryStage.ACCEPT,
          DeliveryDocStatus.DRAFT, accept.toString(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
          state.baselinePaths(), state.baselineConfirmed(), 0, 0, false, items, false,
          "", "", null, state.turnPath(), false, false, true);
      persist();
      return null;
    } catch (Exception ignored) {
      return "无法读取已确认的产品设计，不能进入验收。请检查产品设计文件。";
    }
  }

  public synchronized String rollbackTo(DeliveryStage stage) {
    if (!state.active() || stage == null || !stage.documentStage()) {
      return "当前不能退回该文档阶段。";
    }
    official.entrySet().removeIf(entry -> entry.getKey().ordinal() >= stage.ordinal());
    boolean productOfficial = stage.ordinal() > DeliveryStage.PRODUCT_DESIGN.ordinal() && state.productDesignOfficial();
    boolean techOfficial = false;
    Path doc = Path.of(state.docRoot()).resolve(DeliveryDocLocator.fileName(stage));
    state = new DeliverySessionState(
        true, state.goalText(), "", state.taskShortName(), stage, DeliveryDocStatus.DRAFT,
        doc.toString(), state.docRoot(), state.skipMrd(), state.combinedPrd(), state.baselinePaths(),
        state.baselineConfirmed(), 0, 0, false, List.of(), false, "", "", null,
        state.turnPath(), false, false, true, productOfficial, techOfficial);
    persist();
    return "已退回" + stage.label() + "。其后各阶段正式稿已失效，文件仍保留。";
  }

  public synchronized ModelRole currentRole() {
    if (!state.active()) return ModelRole.EXPLORE;
    return switch (state.stage()) {
      case READ -> ModelRole.EXPLORE;
      case MRD, PRD, PRODUCT_DESIGN, TECHNICAL_DESIGN -> ModelRole.DESIGN;
      case IMPLEMENT -> ModelRole.IMPLEMENT;
      case ACCEPT -> state.hasFailedAcceptance() ? ModelRole.IMPLEMENT : ModelRole.REVIEW;
      case CLOSED -> ModelRole.REVIEW;
    };
  }

  public synchronized String promptBlock() {
    if (state.turnPath() == DeliveryPath.ASK_PATH || state.awaitingPathChoice()) {
      return "本轮只询问进入交付还是按日常处理，不要改业务代码。";
    }
    if (!state.active()) return "";
    if (state.stage() == DeliveryStage.READ && wantsMidStage(state.goalText()) && !state.baselineConfirmed()) {
      if (state.baselinePaths().isEmpty()) {
        return "当前交付任务：" + state.taskShortName()
            + "。阶段：阅读。要从中间阶段开始，请指出已有正式稿路径。确认基线前不进入后续阶段。";
      }
      return "当前交付任务：" + state.taskShortName()
          + "。阶段：阅读。请先阅读这些基线文档并确认它们是本次基线："
          + String.join("、", state.baselinePaths()) + "。";
    }
    String writable = switch (state.stage()) {
      case READ -> "当前只能阅读和探索。";
      case MRD, PRD, PRODUCT_DESIGN, TECHNICAL_DESIGN -> "当前只能写 " + state.currentDocPath() + "。";
      case IMPLEMENT -> "技术设计已确认后可以改业务代码。实现完成后最终回复写明“实现完成，进入验收”。";
      case ACCEPT -> "可以写验收记录并跑验证命令。有失败场景后才能修业务代码。";
      case CLOSED -> "本次交付已收口。";
    };
    return "当前交付任务：" + state.taskShortName()
        + "。阶段：" + state.stage().label()
        + "。文档状态：" + state.docStatus().label()
        + "。" + writable
        + "产品设计未确认不写技术设计，技术设计未确认不改业务代码。不能口头跳过这两道确认。"
        + "当前文档：" + state.currentDocPath();
  }

  public synchronized boolean needsProjectMap(String taskText) {
    if (state.active() || state.turnPath() == DeliveryPath.ENTER) return true;
    String text = taskText == null ? "" : taskText;
    return text.contains("大型项目") || text.contains("跨模块") || text.contains("理解这个项目");
  }

  public synchronized boolean needsConfirmUi() {
    return state.awaitingResumeChoice()
        || state.awaitingPathChoice()
        || needsBaselineConfirm()
        || state.docStatus() == DeliveryDocStatus.PENDING_CONFIRM
        || (state.stage() == DeliveryStage.ACCEPT && !state.acceptanceItems().isEmpty() && !state.hasFailedAcceptance());
  }

  public synchronized boolean needsBaselineConfirm() {
    return state.active()
        && state.stage() == DeliveryStage.READ
        && state.mapReady()
        && wantsMidStage(state.goalText())
        && !state.baselineConfirmed()
        && !state.baselinePaths().isEmpty();
  }

  private void enter(String goal) {
    String shortName = DeliveryDocLocator.shortName(null, goal, cwd);
    Path root = DeliveryDocLocator.resolveRoot(cwd, shortName);
    boolean needMrd = goal.contains("市场") || goal.contains("MRD") || goal.contains("问题定义");
    boolean combined = goal.contains("写成一份") || goal.contains("需求和产品设计");
    official.clear();
    state = new DeliverySessionState(
        true, goal, "", shortName, DeliveryStage.READ, DeliveryDocStatus.NONE, "",
        root.toString(), !needMrd, combined, List.of(), false, 0, 0, false, List.of(), false,
        "", "", null, DeliveryPath.ENTER, false, false, false, false, false);
  }

  private void exit() {
    if (!state.active()) {
      state = withTurnPath(state, DeliveryPath.DAILY);
      persist();
      return;
    }
    state = copyFlags(state, false, state.goalText(), "", state.taskShortName(), state.stage(),
        state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(), state.shouldFixCount(),
        state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        state.taskShortName(), state.docRoot(), state.stage(),
        DeliveryPath.EXIT, false, false, state.mapReady());
    persist();
  }

  private void resumeLast() {
    Path root = Path.of(state.lastExitedRoot());
    DeliveryStage stage = state.lastExitedStage() == null ? DeliveryStage.READ : state.lastExitedStage();
    Path doc = root.resolve(DeliveryDocLocator.fileName(stage));
    state = new DeliverySessionState(
        true, state.goalText(), "", state.lastExitedTask(), stage, DeliveryDocStatus.DRAFT,
        doc.toString(), root.toString(), state.skipMrd(), state.combinedPrd(), List.of(), true,
        0, 0, false, List.of(), false, "", "", null, DeliveryPath.CONTINUE, false, false, true,
        state.productDesignOfficial(), state.technicalDesignOfficial());
  }

  private void clearLastExited() {
    state = copyFlags(state, state.active(), state.goalText(), state.pendingGoalText(), state.taskShortName(),
        state.stage(), state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(),
        state.combinedPrd(), state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(),
        state.shouldFixCount(), state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        "", "", null, state.turnPath(), state.awaitingPathChoice(), false, state.mapReady());
  }

  private void maybeLeaveRead(String userText) {
    if (!state.active() || state.stage() != DeliveryStage.READ || !state.mapReady()) return;
    String text = (state.goalText() + " " + safe(userText));
    if (text.contains("停在阅读")) return;
    if (wantsMidStage(text) && !state.baselineConfirmed()) return;
    if (wantsMidStage(text) && state.baselineConfirmed()) {
      startFromBaseline();
      return;
    }
    DeliveryStage next = DeliveryStage.PRD;
    if (!state.skipMrd() || text.contains("MRD") || text.contains("市场")) next = DeliveryStage.MRD;
    if (state.combinedPrd()) next = DeliveryStage.PRODUCT_DESIGN;
    startStage(next);
  }

  private void noteBaselinePaths(String userText) {
    if (!state.active() || state.baselineConfirmed()) return;
    String text = state.goalText() + " " + safe(userText);
    if (!wantsMidStage(text) && state.baselinePaths().isEmpty()) return;
    LinkedHashSet<String> found = new LinkedHashSet<>(state.baselinePaths());
    Matcher matcher = MD_PATH.matcher(text);
    while (matcher.find()) found.add(matcher.group(1));
    if (found.isEmpty()) return;
    state = copyFlags(state, true, state.goalText(), state.pendingGoalText(), state.taskShortName(), state.stage(),
        state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        new ArrayList<>(found), state.baselineConfirmed(), state.mustFixCount(), state.shouldFixCount(),
        state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), state.awaitingPathChoice(), state.awaitingResumeChoice(), state.mapReady());
  }

  private static boolean wantsMidStage(String text) {
    String value = text == null ? "" : text;
    return value.contains("中间阶段") || value.contains("已有正式稿");
  }

  private void markBaselineOfficial(List<String> baseline) {
    boolean product = false;
    boolean tech = false;
    for (String path : baseline) {
      if (path.endsWith("product-design.md")) {
        official.put(DeliveryStage.PRODUCT_DESIGN, DeliveryDocStatus.OFFICIAL);
        product = true;
      }
      if (path.endsWith("technical-design.md")) {
        official.put(DeliveryStage.TECHNICAL_DESIGN, DeliveryDocStatus.OFFICIAL);
        tech = true;
      }
    }
    state = withOfficialFlags(state, state.productDesignOfficial() || product, state.technicalDesignOfficial() || tech);
  }

  private void startFromBaseline() {
    boolean hasTech = state.baselinePaths().stream().anyMatch(path -> path.endsWith("technical-design.md"));
    boolean hasProduct = state.baselinePaths().stream().anyMatch(path -> path.endsWith("product-design.md"));
    boolean hasPrd = state.baselinePaths().stream().anyMatch(path -> path.endsWith("prd.md"));
    if (hasTech && state.technicalDesignOfficial()) {
      state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), DeliveryStage.IMPLEMENT,
          DeliveryDocStatus.NONE, "", state.docRoot(), state.skipMrd(), state.combinedPrd(),
          state.baselinePaths(), true, 0, 0, false, List.of(), false,
          "", "", null, state.turnPath(), false, false, true);
      return;
    }
    if (hasProduct && state.productDesignOfficial()) {
      startStage(DeliveryStage.TECHNICAL_DESIGN);
      return;
    }
    if (hasPrd) {
      startStage(DeliveryStage.PRODUCT_DESIGN);
      return;
    }
    startStage(DeliveryStage.PRD);
  }

  private void advanceAfterOfficial() {
    DeliveryStage next = switch (state.stage()) {
      case MRD -> DeliveryStage.PRD;
      case PRD -> state.combinedPrd() ? DeliveryStage.PRODUCT_DESIGN : DeliveryStage.PRODUCT_DESIGN;
      case PRODUCT_DESIGN -> DeliveryStage.TECHNICAL_DESIGN;
      case TECHNICAL_DESIGN -> DeliveryStage.IMPLEMENT;
      default -> state.stage();
    };
    if (next == DeliveryStage.IMPLEMENT) {
      state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), next,
          DeliveryDocStatus.NONE, "", state.docRoot(), state.skipMrd(), state.combinedPrd(),
          state.baselinePaths(), state.baselineConfirmed(), 0, 0, false, List.of(), false,
          "", "", null, state.turnPath(), false, false, true);
      return;
    }
    startStage(next);
  }

  private void startStage(DeliveryStage stage) {
    Path doc = Path.of(state.docRoot()).resolve(DeliveryDocLocator.fileName(stage));
    try {
      Files.createDirectories(doc.getParent());
    } catch (Exception ignored) {
      // 目录创建失败时仍记录路径，后续写入会给出失败原因。
    }
    state = copyFlags(state, true, state.goalText(), "", state.taskShortName(), stage,
        DeliveryDocStatus.DRAFT, doc.toString(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), 0, 0, false, List.of(), false,
        "", "", null, state.turnPath(), false, false, true);
  }

  private void markOfficialFile() {
    Path doc = Path.of(state.currentDocPath());
    try {
      allowingOfficialWrite = true;
      Path resolved = CanonicalPath.resolve(doc);
      Path root = CanonicalPath.resolve(cwd);
      if (!resolved.startsWith(root)) return;
      String before = Files.exists(resolved) ? Files.readString(resolved) : "";
      String after = before.contains("文档状态")
          ? before.replace("草案", "正式稿").replace("草稿", "正式稿").replace("待确认", "正式稿")
          : "| 文档状态 | 正式稿 |\n\n" + before;
      Files.createDirectories(resolved.getParent());
      Files.writeString(resolved, after);
    } catch (Exception ignored) {
      // 标正式稿失败时仍推进内存状态，下一轮提示用户检查文档。
    } finally {
      allowingOfficialWrite = false;
    }
  }

  private void persist() {
    persistHook.run();
  }

  private static String safe(String text) {
    return text == null ? "" : text;
  }

  private static DeliverySessionState withTurnPath(DeliverySessionState state, DeliveryPath path) {
    return copyFlags(state, state.active(), state.goalText(), state.pendingGoalText(), state.taskShortName(),
        state.stage(), state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(),
        state.combinedPrd(), state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(),
        state.shouldFixCount(), state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        path, false, state.awaitingResumeChoice(), state.mapReady());
  }

  private static DeliverySessionState withDocStatus(DeliverySessionState state, DeliveryDocStatus status) {
    return copyFlags(state, state.active(), state.goalText(), state.pendingGoalText(), state.taskShortName(),
        state.stage(), status, state.currentDocPath(), state.docRoot(), state.skipMrd(),
        state.combinedPrd(), state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(),
        state.shouldFixCount(), state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(),
        state.turnPath(), state.awaitingPathChoice(), state.awaitingResumeChoice(), state.mapReady());
  }

  private static DeliverySessionState withOfficialFlags(
      DeliverySessionState state, boolean productDesignOfficial, boolean technicalDesignOfficial) {
    return new DeliverySessionState(
        state.active(), state.goalText(), state.pendingGoalText(), state.taskShortName(), state.stage(),
        state.docStatus(), state.currentDocPath(), state.docRoot(), state.skipMrd(), state.combinedPrd(),
        state.baselinePaths(), state.baselineConfirmed(), state.mustFixCount(), state.shouldFixCount(),
        state.reviewRecorded(), state.acceptanceItems(), state.hasFailedAcceptance(),
        state.lastExitedTask(), state.lastExitedRoot(), state.lastExitedStage(), state.turnPath(),
        state.awaitingPathChoice(), state.awaitingResumeChoice(), state.mapReady(),
        productDesignOfficial, technicalDesignOfficial);
  }

  private static DeliverySessionState copyFlags(
      DeliverySessionState state,
      boolean active,
      String goalText,
      String pendingGoalText,
      String taskShortName,
      DeliveryStage stage,
      DeliveryDocStatus docStatus,
      String currentDocPath,
      String docRoot,
      boolean skipMrd,
      boolean combinedPrd,
      List<String> baselinePaths,
      boolean baselineConfirmed,
      int mustFixCount,
      int shouldFixCount,
      boolean reviewRecorded,
      List<AcceptanceItem> acceptanceItems,
      boolean hasFailedAcceptance,
      String lastExitedTask,
      String lastExitedRoot,
      DeliveryStage lastExitedStage,
      DeliveryPath turnPath,
      boolean awaitingPathChoice,
      boolean awaitingResumeChoice,
      boolean mapReady
  ) {
    return new DeliverySessionState(
        active, goalText, pendingGoalText, taskShortName, stage, docStatus, currentDocPath, docRoot,
        skipMrd, combinedPrd, baselinePaths, baselineConfirmed, mustFixCount, shouldFixCount,
        reviewRecorded, acceptanceItems, hasFailedAcceptance, lastExitedTask, lastExitedRoot,
        lastExitedStage, turnPath, awaitingPathChoice, awaitingResumeChoice, mapReady,
        state.productDesignOfficial(), state.technicalDesignOfficial());
  }
}
