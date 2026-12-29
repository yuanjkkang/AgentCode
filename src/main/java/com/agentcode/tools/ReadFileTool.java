package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.tool.MediaAttachment;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * 按行读取工作区文本。默认最多返回 400 行，并带 {@code 行号|文本} 前缀。
 * 图片和 PDF 按媒体种类分流，不把二进制写进对话。
 */
public class ReadFileTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return WorkspaceFileAccess.canReadInParallel(context, input);
  }

  @Override public String name() { return "read_file"; }
  @Override public String description() {
    return "Read a UTF-8 text file by lines. Returns numbered lines and truncates large files. "
        + "Images return metadata plus an attachment; PDFs extract text then page the same way.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("path", JsonSchemas.stringProp("File path to read"));
    props.set("startLine", JsonSchemas.integerProp("1-based start line (default: 1)"));
    props.set("limit", JsonSchemas.integerProp("Maximum number of lines to return (default: up to 1000 lines or about 40000 characters)"));
    return JsonSchemas.required(schema, "path");
  }

  /** 取出调用方给出的路径，兼容常见别名。记账和探索收集路径共用这里。 */
  public static String requestedPath(JsonNode input) {
    return JsonSchemas.textAny(input, "", "path", "file_path", "filepath", "filePath");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) throws Exception {
    String rawPath = requestedPath(input);
    if (rawPath.isBlank()) return ToolResult.error("path is required");
    WorkspaceFileAccess.ResolvedPath resolved = WorkspaceFileAccess.resolveReadable(context, rawPath);
    if (!resolved.ok()) return ToolResult.error(resolved.error());
    Path file = resolved.path();
    if (!Files.exists(file)) return ToolResult.error("File not found: " + rawPath);
    if (!Files.isRegularFile(file)) return ToolResult.error("Not a regular file: " + rawPath);
    long size = Files.size(file);
    if (size > WorkspaceFileAccess.MAX_FILE_BYTES) {
      return ToolResult.error("File is too large to read (" + (size / 1_048_576) + " MB): " + rawPath
          + ". Use grep_files to search within large files.");
    }

    String fileName = file.getFileName() == null ? rawPath : file.getFileName().toString();
    MediaKind kind = MediaKind.fromFileName(fileName);
    if (kind == MediaKind.IMAGE) {
      return readImage(rawPath, file, fileName, size, context);
    }
    if (kind == MediaKind.PDF) {
      return readPdf(rawPath, file, input, context);
    }
    return readText(rawPath, file, input, context);
  }

  private static ToolResult readImage(String rawPath, Path file, String fileName, long size, ToolContext context)
      throws Exception {
    if (!context.supportsImages()) {
      return ToolResult.error("当前模型不能看图");
    }
    String mediaType = MediaKind.imageMediaType(fileName);
    byte[] bytes = Files.readAllBytes(file);
    String output = withSecretReadNotice(context, file,
        "Image " + fileName + " (" + mediaType + ", " + size + " bytes)");
    return ToolResult.ok(output, List.of(new MediaAttachment(rawPath, mediaType, size, bytes)));
  }

  private static ToolResult readPdf(String rawPath, Path file, JsonNode input, ToolContext context) {
    try (PDDocument document = Loader.loadPDF(file.toFile())) {
      if (document.isEncrypted()) {
        return ToolResult.error("PDF is encrypted and cannot be read: " + rawPath);
      }
      String text = new PDFTextStripper().getText(document);
      return pageLines(file, splitLines(text), input, context);
    } catch (InvalidPasswordException error) {
      return ToolResult.error("PDF is encrypted and cannot be read: " + rawPath);
    } catch (Exception error) {
      return ToolResult.error("PDF could not be read: " + rawPath);
    }
  }

  private static ToolResult readText(String rawPath, Path file, JsonNode input, ToolContext context) throws Exception {
    List<String> lines;
    try {
      lines = Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (CharacterCodingException error) {
      return ToolResult.error("File is not valid UTF-8 text: " + rawPath);
    }
    return pageLines(file, lines, input, context);
  }

  private static ToolResult pageLines(Path file, List<String> lines, JsonNode input, ToolContext context) {
    boolean paged = JsonSchemas.has(input, "startLine")
        || JsonSchemas.has(input, "offset")
        || JsonSchemas.has(input, "limit");
    int startLine = JsonSchemas.integerAny(input, 1, "startLine", "offset");
    int limit = JsonSchemas.integer(input, "limit", WorkspaceFileAccess.DEFAULT_READ_LINES);
    if (startLine < 1 || limit < 1) {
      return ToolResult.error("startLine and limit must be >= 1");
    }
    int total = lines.size();
    if (!JsonSchemas.has(input, "limit")) limit = defaultLimit(lines, startLine - 1);
    if (!paged && total <= limit) {
      return ToolResult.ok(withSecretReadNotice(context, file, formatLines(lines, 1, total)));
    }
    if (startLine > total) {
      return ToolResult.ok("[truncated: showing lines none of " + total
          + ". Call read_file with startLine=1]");
    }
    int fromIndex = startLine - 1;
    int toIndex = Math.min(total, fromIndex + limit);
    String body = formatLines(lines.subList(fromIndex, toIndex), startLine, toIndex);
    if (toIndex < total) {
      body = body + "\n[truncated: showing lines " + startLine + "-" + toIndex
          + " of " + total + ". Call read_file with startLine=" + (toIndex + 1) + "]";
    }
    return ToolResult.ok(withSecretReadNotice(context, file, body));
  }

  /** 默认读取量取行数和字符数中先到的上限，至少返回一行。 */
  private static int defaultLimit(List<String> lines, int fromIndex) {
    int chars = 0;
    int count = 0;
    for (int i = fromIndex; i < lines.size() && count < WorkspaceFileAccess.DEFAULT_READ_LINES; i++) {
      chars += Integer.toString(i + 1).length() + 2 + lines.get(i).length();
      if (count > 0 && chars > WorkspaceFileAccess.DEFAULT_READ_CHARS) break;
      count++;
    }
    return Math.max(1, count);
  }

  private static List<String> splitLines(String text) {
    if (text == null || text.isEmpty()) return List.of();
    String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
    if (normalized.endsWith("\n")) normalized = normalized.substring(0, normalized.length() - 1);
    if (normalized.isEmpty()) return List.of();
    String[] parts = normalized.split("\n", -1);
    List<String> lines = new ArrayList<>(parts.length);
    for (String part : parts) lines.add(part);
    return lines;
  }

  private static String withSecretReadNotice(ToolContext context, Path file, String body) {
    if (!WorkspaceFileAccess.pathRules(context).canOfferSecretRead(file)) return body;
    return body + "\n[内容将进入对话]";
  }

  private static String formatLines(List<String> lines, int startLine, int endLine) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < lines.size(); i++) {
      if (i > 0) out.append('\n');
      out.append(startLine + i).append('|').append(lines.get(i));
    }
    return out.toString();
  }
}
