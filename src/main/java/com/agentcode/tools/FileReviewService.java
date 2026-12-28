package com.agentcode.tools;

import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;
import com.github.difflib.patch.Patch;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewRequest;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolResult;
import com.agentcode.undo.UndoStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 写文件固定管道：内容比较、路径权限、生成 Diff、用户审查、落盘前复核、落盘、记录 undo。
 *
 * <p>拒绝、审查失败，或审查期间文件被改过，都不写文件，也不记 undo。
 * 改前询问和本轮允许编辑下跳过单次 Diff 审查，本轮结束后由 TurnReviewService 集中审查。
 * 全部询问仍每次写入前确认 Diff。
 */
final class FileReviewService {
  private FileReviewService() {
  }

  static ToolResult reviewAndWrite(Path file, String before, String after, ToolContext context, String verb) throws Exception {
    if (before.equals(after)) {
      return ToolResult.ok("No changes for " + file);
    }
    var writePermission = context.permissions().checkWrite(file);
    if (!writePermission.allowed()) {
      String denial = writePermission.denialMessage();
      if (denial == null || denial.isBlank()) {
        denial = "Write path is not allowed: " + file;
      }
      return ToolResult.error(denial + context.permissions().formatLastDenialFeedback());
    }
    String deliveryDenial = com.agentcode.delivery.DeliveryWritePolicy.denyWrite(context, file, after);
    if (deliveryDenial != null) return ToolResult.error(deliveryDenial);

    String diff = unifiedDiff(file, before, after);

    // 全部询问仍每次写入前确认 Diff；改前询问和本轮允许编辑直接落盘，本轮结束后集中审查。
    if (needsPerWriteReview(context)) {
      FileReviewDecision decision;
      try {
        decision = context.fileReviewPrompt().review(new FileReviewRequest(file, verb, diff));
      } catch (Exception error) {
        return ToolResult.error("Diff review failed: " + (error.getMessage() == null ? error.toString() : error.getMessage()));
      }
      if (decision == null || !decision.accepted()) {
        String feedback = decision == null || decision.feedback() == null ? "" : " " + decision.feedback();
        return ToolResult.error("Diff rejected for " + file + "." + feedback);
      }
    }

    String current = Files.exists(file) ? Files.readString(file) : "";
    if (!current.equals(before)) {
      return ToolResult.error("File changed during Diff review: " + file);
    }

    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    Files.writeString(file, after);

    // 写入成功后再保存写前状态，避免写入失败留下并未发生的 undo 记录。
    String toolCallId = context.toolCallId();
    if (toolCallId != null) {
      try {
        new UndoStore(context.cwd()).save(toolCallId, verb, file, before);
      } catch (Exception e) {
        System.err.println("[AgentCode] Failed to save undo record: " + e.getMessage());
      }
    }

    return ToolResult.ok(verb + " " + file + "\n" + diff);
  }

  /** 只有全部询问需要在每次写入前确认 Diff。改前询问和本轮允许编辑跳过，本轮结束后集中审查。无头和对外 MCP 仍走原有提示策略，保持失败关闭。 */
  private static boolean needsPerWriteReview(ToolContext context) {
    ModeController mode = context.modeController();
    if (mode == null) return true;
    // 无头和对外 MCP 不跳过单次审查，仍由原有 RejectingFileReviewPrompt 或 SavedAllowFileReviewPrompt 决定。
    if (context.headless()) return true;
    return mode.current() == AgentMode.ASK_ALL;
  }

  static String unifiedDiff(Path file, String before, String after) {
    List<String> beforeLines = before.isEmpty() ? List.of() : before.lines().toList();
    List<String> afterLines = after.isEmpty() ? List.of() : after.lines().toList();
    Patch<String> patch = DiffUtils.diff(beforeLines, afterLines);
    List<String> lines = UnifiedDiffUtils.generateUnifiedDiff(
        file.toString(), file.toString(), beforeLines, patch, 3);
    return String.join("\n", lines);
  }
}
