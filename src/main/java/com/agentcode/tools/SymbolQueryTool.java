package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.context.SymbolIndexService;
import com.agentcode.context.SymbolKind;
import com.agentcode.context.SymbolQueryHit;
import com.agentcode.context.SymbolQueryResult;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 只读符号查询。定义、引用和实现共用同一套参数、范围和失败说明。
 *
 * <p>单行查询结果只算检索证据；带上下文时把对应路径放进结果的附带信息。情报失败时返回固定说明，本轮继续。
 */
public final class SymbolQueryTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return WorkspaceFileAccess.canReadInParallel(context, input);
  }

  public enum Kind {
    DEFINITION,
    REFERENCES,
    IMPLEMENTATIONS
  }

  // 说明行不含半角冒号，避免被当成命中行。
  private static final String TYPE_REFERENCE_NOTICE = "这是类型名引用。字段上的方法调用还要再搜索或阅读这些文件。";

  private final Kind kind;
  private final SymbolIndexService index;

  public SymbolQueryTool(Kind kind, SymbolIndexService index) {
    this.kind = kind;
    this.index = index == null ? new SymbolIndexService() : index;
  }

  /** 循环用它拿到与工具共用的情报服务，避免再扫一份。 */
  public SymbolIndexService index() {
    return index;
  }

  @Override
  public String name() {
    return switch (kind) {
      case DEFINITION -> "find_definition";
      case REFERENCES -> "find_references";
      case IMPLEMENTATIONS -> "find_implementations";
    };
  }

  @Override
  public String description() {
    return switch (kind) {
      case DEFINITION -> "Find where a symbol is defined. Returns path and line. Duplicate names are all listed. Set withContext=true to include surrounding code.";
      case REFERENCES -> "Find Java references of a symbol. Single-line hits are not behavior evidence. Set withContext=true to include surrounding code and the enclosing method.";
      case IMPLEMENTATIONS -> "Find Java types that implement or extend a symbol. Set withContext=true to include surrounding code.";
    };
  }

  @Override
  public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("symbol", JsonSchemas.stringProp("Symbol name to look up"));
    props.set("path", JsonSchemas.stringProp("Optional file or directory to narrow the search"));
    SearchContextExpander.addSchema(props);
    return JsonSchemas.required(schema, "symbol");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    String symbol = JsonSchemas.text(input, "symbol", "");
    if (symbol.isBlank()) return ToolResult.error("symbol is required");
    SearchContextExpander.Options options = SearchContextExpander.options(input);
    if (options.error() != null) return ToolResult.error(options.error());
    String scope = null;
    String rawPath = JsonSchemas.text(input, "path", "");
    if (!rawPath.isBlank()) {
      WorkspaceFileAccess.ResolvedPath resolved = WorkspaceFileAccess.resolveReadable(context, rawPath);
      if (!resolved.ok()) return ToolResult.error(resolved.error());
      Path root = CanonicalPath.resolve(context.cwd());
      Path target = resolved.path();
      scope = root.equals(target) ? "." : root.relativize(target).toString().replace('\\', '/');
    }
    SymbolQueryResult result = switch (kind) {
      case DEFINITION -> index.findDefinition(context.cwd(), symbol, scope);
      case REFERENCES -> index.findReferences(context.cwd(), symbol, scope);
      case IMPLEMENTATIONS -> index.findImplementations(context.cwd(), symbol, scope);
    };
    if (result.failed()) {
      return ToolResult.ok(SymbolIndexService.UNAVAILABLE_NOTICE);
    }
    if (result.unsupported()) {
      return ToolResult.ok(formatUnsupported(result));
    }
    if (result.hits().isEmpty()) {
      return ToolResult.ok(emptyMessage(symbol));
    }
    if (options.enabled()) {
      boolean typeReference = kind == Kind.REFERENCES && isType(context.cwd(), symbol);
      List<SearchContextExpander.Hit> hits = new ArrayList<>();
      for (SymbolQueryHit hit : result.hits()) {
        hits.add(new SearchContextExpander.Hit(hit.path(), hit.line(), formatHit(hit)));
      }
      var expanded = SearchContextExpander.expand(context, hits, options.lines(), typeReference, 300);
      String output = withNotes(result, expanded.text());
      if (typeReference) {
        output = output + "\n" + TYPE_REFERENCE_NOTICE + "可以用 grep_files 并设置 withContext=true 搜索字段上的方法调用。";
      }
      return expanded.toResult(output);
    }
    String output = formatHits(result);
    if (kind == Kind.REFERENCES && isType(context.cwd(), symbol)) {
      output = output + "\n" + TYPE_REFERENCE_NOTICE;
    }
    return ToolResult.ok(output);
  }

  /** 情报里有定义时按定义种类判断；仓库外的类型按首字母大写判断。 */
  private boolean isType(Path cwd, String symbol) {
    List<SymbolQueryHit> definitions = index.findDefinition(cwd, symbol, null).hits();
    if (definitions.isEmpty()) return Character.isUpperCase(symbol.trim().charAt(0));
    return definitions.stream().anyMatch(hit -> hit.kind() == SymbolKind.TYPE);
  }

  private String emptyMessage(String symbol) {
    String what = switch (kind) {
      case DEFINITION -> "没有找到定义";
      case REFERENCES -> "没有找到引用";
      case IMPLEMENTATIONS -> "没有找到实现";
    };
    return what + "。symbol=" + symbol + " 下一步：换符号名、先读相关文件，或把该处标成未知。";
  }

  private String formatHits(SymbolQueryResult result) {
    List<String> lines = new ArrayList<>();
    for (SymbolQueryHit hit : result.hits()) {
      lines.add(formatHit(hit));
    }
    return withNotes(result, String.join("\n", lines));
  }

  private static String withNotes(SymbolQueryResult result, String body) {
    List<String> lines = new ArrayList<>();
    lines.add(body);
    if (result.hits().size() > 1) {
      lines.add("同名符号已全部列出。下一步：指定路径缩小范围，或先读这些候选文件。");
    }
    if (result.truncated()) {
      lines.add("已截断：只返回前 " + SymbolIndexService.MAX_HITS + " 条。");
    }
    return String.join("\n", lines);
  }

  private String formatUnsupported(SymbolQueryResult result) {
    StringBuilder out = new StringBuilder(result.message());
    if (!result.message().contains("尚未提供")) {
      out.append("尚未提供。");
    }
    out.append(" 下一步：改用读文件和搜索，或把未查清的部分标成未知。");
    if (!result.hits().isEmpty()) {
      out.append("\n已有定位：");
      for (SymbolQueryHit hit : result.hits()) {
        out.append("\n").append(formatHit(hit));
      }
    }
    return out.toString();
  }

  private String formatHit(SymbolQueryHit hit) {
    return switch (kind) {
      case DEFINITION -> {
        String kindLabel = hit.kind() == null ? "type" : hit.kind().name().toLowerCase();
        yield kindLabel + " " + hit.name() + " " + hit.path() + ":" + hit.line();
      }
      case REFERENCES -> hit.path() + ":" + hit.line() + ": " + hit.summary();
      case IMPLEMENTATIONS -> hit.name() + " " + hit.path() + ":" + hit.line();
    };
  }
}
