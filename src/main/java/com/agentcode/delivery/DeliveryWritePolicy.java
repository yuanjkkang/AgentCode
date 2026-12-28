package com.agentcode.delivery;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.TurnIntent;
import com.agentcode.tool.ToolContext;
import java.nio.file.Path;
import java.util.Set;

/**
 * 交付路径上的写入和命令拦截。
 *
 * <p>未注入交付控制器时不追加拦截。只靠提示词不算完成。
 */
public final class DeliveryWritePolicy {
  private static final Set<String> WRITE_TOOLS = Set.of(
      "write_file", "edit_file", "patch_file", "modify_file");
  private static final Set<String> COMMAND_TOOLS = Set.of("run_command", "background_tasks");
  private static final Set<String> STATE_TOOLS = Set.of(
      "undo", "undo_all", "checkpoint_restore",
      "save_memory", "delete_memory", "todo_create", "todo_update");

  private DeliveryWritePolicy() {
  }

  public static boolean applies(ToolContext context) {
    DeliveryController controller = context == null ? null : context.deliveryController();
    if (controller == null) return false;
    DeliverySessionState state = controller.snapshot();
    return state.active() || state.turnPath() == DeliveryPath.ASK_PATH || state.awaitingPathChoice();
  }

  public static String denyTool(ToolContext context, String toolName, boolean mcpReadOnly) {
    if (!applies(context) || toolName == null) return null;
    DeliveryController controller = context.deliveryController();
    DeliverySessionState state = controller.snapshot();
    AgentMode mode = context.modeController() == null ? null : context.modeController().current();
    if (state.turnPath() == DeliveryPath.ASK_PATH || state.awaitingPathChoice()) {
      if (isReadTool(toolName) || mcpReadOnly) return null;
      return "本轮只询问进入交付还是日常处理，未改文件。请选择进入交付，或按日常处理。";
    }
    if (!state.active()) return null;
    if (toolName.startsWith("mcp_")) {
      if (state.stage() == DeliveryStage.READ || state.stage().documentStage()) {
        return mcpReadOnly ? null : "当前是阅读或文档阶段，只能调用只读 MCP。";
      }
      return null;
    }
    if ((mode == AgentMode.PLAN || mode == AgentMode.READONLY)
        && (WRITE_TOOLS.contains(toolName) || COMMAND_TOOLS.contains(toolName)
        || "present_delivery_doc".equals(toolName) || "record_delivery_review".equals(toolName))) {
      return mode == AgentMode.PLAN
          ? "当前是计划模式，不能写交付文档。请切换到可写模式后再写。"
          : "当前是只读模式，不能写交付文档。请切换到可写模式后再写。";
    }
    if (context.turnIntent() == TurnIntent.ANSWER
        && (WRITE_TOOLS.contains(toolName) || COMMAND_TOOLS.contains(toolName) || STATE_TOOLS.contains(toolName))) {
      return "本轮只要评估，未改文件。如需修订当前阶段文档，请明确说 review 或修订文档。";
    }
    if (state.stage() == DeliveryStage.READ) {
      if (WRITE_TOOLS.contains(toolName) || COMMAND_TOOLS.contains(toolName) || STATE_TOOLS.contains(toolName)) {
        return "当前是阅读阶段，只能阅读和探索。请先完成阅读，再写当前阶段文档。";
      }
    }
    if (state.stage().documentStage()) {
      if (COMMAND_TOOLS.contains(toolName)) {
        return "当前是文档阶段，只能写当前阶段交付文档。请先确认本阶段文档，或退出交付路径。";
      }
      if ("undo".equals(toolName) || "undo_all".equals(toolName) || "checkpoint_restore".equals(toolName)) {
        return "当前是文档阶段，只能恢复当前阶段文档。若会改到业务代码，请先确认本阶段文档，或退出交付路径。";
      }
      if (STATE_TOOLS.contains(toolName)) {
        return "当前是文档阶段，不能改记忆或待办。只能写当前阶段交付文档。";
      }
    }
    if (state.stage() == DeliveryStage.TECHNICAL_DESIGN || state.stage() == DeliveryStage.PRODUCT_DESIGN
        || state.stage() == DeliveryStage.MRD || state.stage() == DeliveryStage.PRD
        || state.stage() == DeliveryStage.READ) {
      // 业务代码写入在路径检查里拒绝。
    }
    if ((state.stage() == DeliveryStage.IMPLEMENT || state.stage() == DeliveryStage.ACCEPT)
        && WRITE_TOOLS.contains(toolName)
        && !official(controller, DeliveryStage.TECHNICAL_DESIGN)
        && state.stage() == DeliveryStage.IMPLEMENT) {
      return "技术设计还不是正式稿。请先确认技术设计，或退出交付路径后按日常修改。";
    }
    if (context.headless() && context.modeController() != null
        && context.modeController().current() != AgentMode.EDIT_TURN
        && (WRITE_TOOLS.contains(toolName) || COMMAND_TOOLS.contains(toolName))) {
      if (state.stage().documentStage() || state.stage() == DeliveryStage.IMPLEMENT
          || state.stage() == DeliveryStage.ACCEPT) {
        return "默认无头不能写交付文档，也不能改业务代码。可改用 --mode edit 写草稿；确认正式稿仍须回到交互界面。";
      }
    }
    return null;
  }

  public static String denyWrite(ToolContext context, Path file, String newContent) {
    if (!applies(context) || file == null) return null;
    DeliveryController controller = context.deliveryController();
    DeliverySessionState state = controller.snapshot();
    if (state.turnPath() == DeliveryPath.ASK_PATH || state.awaitingPathChoice()) {
      return "本轮只询问进入交付还是日常处理，未改文件。请选择进入交付，或按日常处理。";
    }
    if (!state.active()) return null;
    AgentMode mode = context.modeController() == null ? null : context.modeController().current();
    if (mode == AgentMode.PLAN || mode == AgentMode.READONLY) {
      return "当前模式不能写文档。请切换到可写模式后再写。";
    }
    if (looksOfficial(newContent) && !controller.allowingOfficialWrite()) {
      return "正式稿只能由用户确认产生。请提交确认，不要自行把文档标成正式稿。";
    }
    Path resolved;
    try {
      resolved = CanonicalPath.resolve(file);
    } catch (Exception error) {
      return "无法解析写入路径。";
    }
    if (resolved.toString().contains("/.agentcode/") || resolved.toString().contains("\\.agentcode\\")) {
      return "交付文档不能写进 .agentcode/。";
    }
    if (state.stage() == DeliveryStage.READ) {
      return "当前是阅读阶段，只能阅读和探索。";
    }
    if (state.stage().documentStage()) {
      if (isCurrentDoc(state, resolved)) return null;
      if (state.stage() == DeliveryStage.TECHNICAL_DESIGN && !official(controller, DeliveryStage.PRODUCT_DESIGN)) {
        return "产品设计还不是正式稿。请先确认或继续改产品设计。";
      }
      return "当前是文档阶段，只能写当前阶段交付文档。";
    }
    if (state.stage() == DeliveryStage.IMPLEMENT) {
      if (!official(controller, DeliveryStage.TECHNICAL_DESIGN)) {
        return "技术设计还不是正式稿。请先确认技术设计，或退出交付路径后按日常修改。";
      }
      return null;
    }
    if (state.stage() == DeliveryStage.ACCEPT) {
      if (isCurrentDoc(state, resolved) || resolved.getFileName().toString().equals("acceptance.md")) return null;
      if (state.hasFailedAcceptance()) return null;
      return "验收阶段默认只能写验收记录。出现失败场景后，才能按实现阶段规则修复业务代码。";
    }
    return null;
  }

  public static String denyCommand(ToolContext context) {
    return denyTool(context, "run_command", false);
  }

  private static boolean official(DeliveryController controller, DeliveryStage stage) {
    return controller.isOfficial(stage);
  }

  private static boolean isCurrentDoc(DeliverySessionState state, Path file) {
    if (state.currentDocPath().isBlank()) return false;
    try {
      return CanonicalPath.resolve(Path.of(state.currentDocPath())).equals(file);
    } catch (Exception error) {
      return file.toString().endsWith(state.currentDocPath());
    }
  }

  private static boolean looksOfficial(String content) {
    if (content == null) return false;
    return content.contains("文档状态 | 正式稿") || content.contains("文档状态: 正式稿")
        || content.contains("| 文档状态 | 正式稿 |");
  }

  private static boolean isReadTool(String toolName) {
    return Set.of(
        "list_files", "grep_files", "glob_files", "read_file",
        "git_status", "git_diff", "git_log",
        "checkpoint_list", "undo_list",
        "list_memory", "todo_list",
        "list_skills", "load_skill",
        "list_mcp_resources", "read_mcp_resource", "list_mcp_prompts", "get_mcp_prompt",
        "ask_user", "explore").contains(toolName);
  }
}
