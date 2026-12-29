package com.agentcode.tools;

import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.EvidenceChecker;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class SearchContextTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  @TempDir Path cwd;
  private ToolContext context;
  private final ToolRegistry tools = DefaultTools.create();

  @BeforeEach
  void setUp() throws Exception {
    context = new ToolContext(cwd, new PermissionManager(cwd));
    for (var kind : SymbolQueryTool.Kind.values()) tools.addTools(List.of(new SymbolQueryTool(kind, null)));
    Files.writeString(cwd.resolve("Store.java"), "public class Store {\n  public void save(String id) {}\n}\n");
    StringBuilder body = new StringBuilder("import x.Store;\npublic class Caller {\n  Store store;\n"
        + "  void saveAfterTurn(String id) {\n");
    for (int i = 0; i < 15; i++) body.append("    // filler ").append(i).append('\n');
    body.append("    if (id != null) {\n      store.save(id);\n    }\n    store.save(\"b\");\n  }\n}\n");
    Files.writeString(cwd.resolve("Caller.java"), body);
  }

  private ToolResult run(String tool, ObjectNode input) {
    return tools.execute(tool, input, context);
  }

  private static ObjectNode in(String k, String v) {
    return MAPPER.createObjectNode().put(k, v);
  }

  private static List<String> paths(String text) {
    return EvidenceChecker.findPathCandidates(text).stream().map(EvidenceChecker.PathCandidate::path).toList();
  }

  @Test
  void pathBoundaries() {
    assertEquals(List.of(), paths("RuntimeConfig.homeDir() agentcode.home user.config Foo.h() a.json"));
    assertEquals(List.of("web/App.jsx", "main.cpp", "build.kts", "A.java"),
        paths("web/App.jsx main.cpp build.kts see A.java."));
    assertEquals(List.of("b.md"), paths("https://example.com/x/a.md 和 b.md"));
    assertEquals(List.of("src/A.java", "src/B.java"), paths("| src/A.java | x |\n```mermaid\nA[\"src/B.java\"]\n```"));
    var candidate = EvidenceChecker.findPathCandidates("看 src/A.java:42 处").getFirst();
    assertEquals(42, candidate.line());
    assertEquals(2, candidate.start());
    assertEquals(15, candidate.end());
  }

  @Test
  void moreRegexHints() {
    for (String p : List.of("persist\\(", "x\\)", "a\\sb", "\\d", "\\bid", "a.+b")) {
      assertTrue(GrepFilesTool.looksLikeRegex(p), p);
    }
    assertTrue(run("grep_files", in("pattern", "store\\.save\\(")).output().contains("已按正则再搜"));
    assertTrue(run("grep_files", in("pattern", "saveAfterTurn\\(")).output().contains("已按正则再搜"));
  }

  @Test
  void defaultReadLimits() throws Exception {
    Files.writeString(cwd.resolve("a.txt"), "line\n".repeat(700));
    assertFalse(run("read_file", in("path", "a.txt")).output().contains("truncated"));
    Files.writeString(cwd.resolve("b.txt"), "line\n".repeat(1200));
    assertTrue(run("read_file", in("path", "b.txt")).output().contains("startLine=1001"));
    assertFalse(run("read_file", in("path", "b.txt").put("limit", 1200)).output().contains("truncated"));
    Files.writeString(cwd.resolve("c.txt"), ("x".repeat(500) + "\n").repeat(200));
    String out = run("read_file", in("path", "c.txt")).output();
    assertTrue(out.length() < 41_000 && out.contains("[truncated"), out.substring(out.length() - 80));
    assertTrue(run("read_file", in("path", "c.txt").put("startLine", 5)).output().contains("[truncated"));
    Files.writeString(cwd.resolve("d.txt"), "x".repeat(50_000) + "\ny\n");
    assertTrue(run("read_file", in("path", "d.txt")).output().contains("startLine=2"));
  }

  @Test
  void plainSearchUnchanged() {
    ToolResult plain = run("grep_files", in("pattern", "store.save(id)"));
    assertEquals("Caller.java:21:       store.save(id);", plain.output());
    assertTrue(plain.details().contextReadPaths().isEmpty());
    assertEquals(plain, run("grep_files", in("pattern", "store.save(id)").put("withContext", false)));
  }

  @Test
  void contextIncludesEnclosingMethod() {
    ToolResult result = run("grep_files", in("pattern", "store.save(id)").put("withContext", true));
    String out = result.output();
    assertTrue(out.contains("所在方法 saveAfterTurn（第 4 行）"), out);
    assertTrue(out.contains("  >  21        store.save(id);"), out);
    assertTrue(out.contains("  |  11 "), out);
    assertEquals(List.of("Caller.java"), result.details().contextReadPaths());
    assertEquals(List.of("Caller.java"), GrepFilesTool.hitPaths(out));
  }

  @Test
  void overlappingHitsMerge() {
    String out = run("grep_files", in("pattern", "store.save").put("context_lines", 3)).output();
    String[] lines = out.split("\n");
    assertTrue(lines[0].startsWith("Caller.java:21:") && lines[1].startsWith("Caller.java:23:"), out);
    assertEquals(1, out.split("所在方法", -1).length - 1);
  }

  @Test
  void pythonMethodAndNoMethod() throws Exception {
    Files.writeString(cwd.resolve("m.py"), "def handle(x):\n    y = 1\n    return target_py(y)\n\ntarget_top = 1\n");
    assertTrue(run("grep_files", in("pattern", "target_py").put("withContext", true)).output().contains("所在方法 handle"));
    assertFalse(run("grep_files", in("pattern", "target_top").put("withContext", true)).output().contains("所在方法"));
  }

  @Test
  void limitsHitsAndBudget() throws Exception {
    for (int i = 0; i < 25; i++) Files.writeString(cwd.resolve("f" + i + ".txt"), "needle\nnext\n");
    ToolResult result = run("grep_files", in("pattern", "needle").put("withContext", true));
    assertEquals(20, result.details().contextReadPaths().size());
    assertTrue(result.output().contains("[其余 5 个命中未带上下文"));
    assertEquals(25, GrepFilesTool.hitPaths(result.output()).size());
    String big = ("z".repeat(230) + "\n").repeat(30) + "huge\n" + ("z".repeat(230) + "\n").repeat(30);
    for (int i = 0; i < 6; i++) Files.writeString(cwd.resolve("g" + i + ".txt"), big);
    ToolResult limited = run("grep_files", in("pattern", "huge").put("contextLines", 30));
    assertTrue(limited.output().length() <= 40_000);
    assertTrue(limited.output().contains("未带上下文"));
  }

  @Test
  void invalidArguments() {
    assertFalse(run("grep_files", in("pattern", "a").put("contextLines", 31)).ok());
    assertFalse(run("grep_files", in("pattern", "a").put("contextLines", 0)).ok());
    assertFalse(run("grep_files", in("pattern", "a").put("withContext", false).put("contextLines", 3)).ok());
    assertFalse(run("find_references", in("symbol", "a").put("contextLines", 99)).ok());
  }

  @Test
  void typeReferencesSkipImports() {
    ToolResult result = run("find_references", in("symbol", "Store").put("withContext", true));
    String out = result.output();
    assertTrue(out.startsWith("Caller.java:1: import x.Store;\nCaller.java:3:"), out);
    assertTrue(out.contains("  >"), out);
    assertTrue(out.contains("withContext"), out);
    ToolResult def = run("find_definition", in("symbol", "Caller").put("withContext", true));
    assertEquals(List.of("Caller.java"), def.details().contextReadPaths());
  }

  @Test
  void protectedFilesNeverExpand() throws Exception {
    Files.writeString(cwd.resolve(".env"), "TOKEN=placeholder\n");
    Files.writeString(cwd.resolve("hidden.txt"), "secret\n");
    Files.writeString(cwd.resolve(".agentcodeignore"), "hidden.txt\n");
    var expanded = SearchContextExpander.expand(context, List.of(
        new SearchContextExpander.Hit(".env", 1, ".env:1: x"),
        new SearchContextExpander.Hit("hidden.txt", 1, "hidden.txt:1: x"),
        new SearchContextExpander.Hit("../outside.txt", 1, "../outside.txt:1: x")), 5, false, 0);
    assertTrue(expanded.readPaths().isEmpty());
    assertFalse(expanded.text().contains("placeholder"));
  }

  @Test
  void cacheKeyIncludesContext() {
    assertNotEquals(GrepFilesTool.searchKey(cwd, in("pattern", "a")),
        GrepFilesTool.searchKey(cwd, in("pattern", "a").put("withContext", true)));
    assertEquals(GrepFilesTool.searchKey(cwd, in("pattern", "a").put("contextLines", 10)),
        GrepFilesTool.searchKey(cwd, in("pattern", "a").put("withContext", true)));
  }
}
