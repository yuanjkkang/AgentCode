package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;
import com.agentcode.undo.UndoRecord;
import com.agentcode.undo.UndoStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class UndoTool implements ToolDefinition {

  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
      .withZone(ZoneId.systemDefault());

  private final Kind kind;

  public UndoTool(Kind kind) {
    this.kind = kind;
  }

  @Override
  public String name() {
    return switch (kind) {
      case UNDO -> "undo";
      case UNDO_LIST -> "undo_list";
      case UNDO_ALL -> "undo_all";
    };
  }

  @Override
  public String description() {
    return switch (kind) {
      case UNDO -> "Undo the last file operation (write, edit, modify, patch) by restoring previous file content. "
          + "Use optional id parameter to undo a specific operation.";
      case UNDO_LIST -> "List all undo records for file operations in this session.";
      case UNDO_ALL -> "Undo all file operations in reverse order.";
    };
  }

  @Override
  public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    if (kind == Kind.UNDO) {
      props.set("id", JsonSchemas.stringProp("Undo record id (omit to undo the latest operation)"));
    }
    return schema;
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) throws Exception {
    UndoStore store = new UndoStore(context.cwd());
    return switch (kind) {
      case UNDO -> runUndo(input, store, context);
      case UNDO_LIST -> runList(store);
      case UNDO_ALL -> runUndoAll(store, context);
    };
  }

  private ToolResult runUndo(JsonNode input, UndoStore store, ToolContext context) throws Exception {
    String id = JsonSchemas.text(input, "id", "");
    UndoRecord record;
    if (!id.isBlank()) {
      record = store.load(id);
      if (record == null) {
        return ToolResult.error("Undo record not found: " + id);
      }
      if (record.undone()) {
        return ToolResult.error("Undo record " + id + " has already been undone.");
      }
    } else {
      record = store.getLatest();
      if (record == null) {
        return ToolResult.ok("No operations to undo.");
      }
    }

    Path file = store.resolveFilePath(record.filePath());
    String currentContent;
    boolean fileExists = Files.exists(file);
    boolean willModify = fileExists || !record.beforeContent().isEmpty();

    // 权限检查：任何会改文件系统的 undo 都必须通过 canWrite。
    if (willModify && !context.permissions().canWrite(file)) {
      return ToolResult.error("Undo write path is not allowed: " + record.filePath()
          + context.permissions().formatLastDenialFeedback());
    }

    if (!fileExists && record.beforeContent().isEmpty()) {
      // 原操作创建了该文件，且文件已经不存在。
      store.markUndone(record.id());
      return ToolResult.ok("Undid " + record.id() + " [" + record.toolName() + "]: file " + record.filePath()
          + " was already deleted.");
    }

    // 防止内存溢出：拒绝把大于 1 MB 的文件读进内存。
    if (fileExists && Files.size(file) > 1_048_576) {
      return ToolResult.error("File is too large to undo (>1 MB): " + record.filePath()
          + ". Use git checkout or manual restore instead.");
    }

    currentContent = fileExists ? Files.readString(file) : "";

    // 执行 undo：恢复 beforeContent
    if (record.beforeContent().isEmpty()) {
      // 原操作创建了该文件，undo 就是删除它
      Files.deleteIfExists(file);
    } else {
      Files.createDirectories(file.getParent());
      Files.writeString(file, record.beforeContent());
    }

    // 创建 redo 记录（当前内容成为 redo 的新 before）
    try {
      store.save(null, "undo", file, currentContent);
    } catch (Exception e) {
      System.err.println("[AgentCode] Failed to save redo record: " + e.getMessage());
    }

    store.markUndone(record.id());

    String diff = generateUndoDiff(record.filePath(), currentContent, record.beforeContent());
    return ToolResult.ok("Undid " + record.id() + " [" + record.toolName() + "]: restored " + record.filePath()
        + "\n" + diff);
  }

  private ToolResult runList(UndoStore store) throws Exception {
    List<UndoRecord> records = store.list(true);
    if (records.isEmpty()) {
      return ToolResult.ok("No undo records.");
    }
    StringBuilder sb = new StringBuilder();
    sb.append(records.size()).append(" undo record(s):\n");
    sb.append(String.format("%-10s %-10s %-8s %-20s %s\n", "ID", "TOOL", "STATUS", "TIME", "FILE"));
    for (UndoRecord r : records) {
      String status = r.undone() ? "undone" : "active";
      String time = TIME_FMT.format(r.timestamp());
      sb.append(String.format("%-10s %-10s %-8s %-20s %s\n",
          r.id(), r.toolName(), status, time, r.filePath()));
    }
    return ToolResult.ok(sb.toString().trim());
  }

  private ToolResult runUndoAll(UndoStore store, ToolContext context) throws Exception {
    List<UndoRecord> active = store.list(false);
    if (active.isEmpty()) {
      return ToolResult.ok("No operations to undo.");
    }

    // 按时间倒序，最新的在前
    java.util.Collections.reverse(active);

    StringBuilder result = new StringBuilder();
    result.append("Undid ").append(active.size()).append(" operation(s):\n");
    int undone = 0;

    for (UndoRecord record : active) {
      try {
        Path file = store.resolveFilePath(record.filePath());
        boolean fileExists = Files.exists(file);
        boolean willModify = fileExists || !record.beforeContent().isEmpty();

        // 权限检查：任何会改文件系统的 undo 都必须通过 canWrite。
        if (willModify && !context.permissions().canWrite(file)) {
          result.append("- ").append(record.id()).append(" [").append(record.toolName()).append("] SKIPPED: ")
              .append("write not allowed for ").append(record.filePath()).append("\n");
          continue;
        }

        // 防止内存溢出：拒绝把大于 1 MB 的文件读进内存。
        if (fileExists && Files.size(file) > 1_048_576) {
          result.append("- ").append(record.id()).append(" [").append(record.toolName()).append("] SKIPPED: ")
              .append("file too large (>1 MB): ").append(record.filePath()).append("\n");
          continue;
        }

        String currentContent = fileExists ? Files.readString(file) : "";

        if (record.beforeContent().isEmpty()) {
          Files.deleteIfExists(file);
        } else {
          Files.createDirectories(file.getParent());
          Files.writeString(file, record.beforeContent());
        }

        // 创建 redo 记录
        try {
          store.save(null, "undo", file, currentContent);
        } catch (Exception ignored) {
          // 尽力而为。
        }

        store.markUndone(record.id());
        result.append("- ").append(record.id()).append(" [").append(record.toolName()).append("] ")
            .append(record.filePath()).append("\n");
        undone++;
      } catch (Exception e) {
        result.append("- ").append(record.id()).append(" [").append(record.toolName()).append("] FAILED: ")
            .append(e.getMessage()).append("\n");
      }
    }

    result.append("\nUndo complete: ").append(undone).append(" reversed.");
    return ToolResult.ok(result.toString());
  }

  private String generateUndoDiff(String filePath, String before, String after) {
    try {
      return FileReviewService.unifiedDiff(Path.of(filePath), before, after);
    } catch (Exception e) {
      return "(diff unavailable: " + e.getMessage() + ")";
    }
  }

  public enum Kind { UNDO, UNDO_LIST, UNDO_ALL }
}
