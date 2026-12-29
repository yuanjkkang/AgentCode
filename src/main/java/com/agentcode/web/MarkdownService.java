package com.agentcode.web;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.fs.WorkspaceRelativePath;
import com.agentcode.session.EvidenceChecker;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.Code;
import org.commonmark.node.CustomNode;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.html.HtmlNodeRendererContext;
import org.commonmark.renderer.html.HtmlRenderer;

/** 为 Web 会话记录提供安全的 CommonMark/GFM 渲染。 */
final class MarkdownService {
  private static final int MAX_CANDIDATES = 100;
  private static final List<Extension> EXTENSIONS = List.of(
      TablesExtension.create(),
      StrikethroughExtension.create(),
      TaskListItemsExtension.create(),
      AutolinkExtension.create());
  private static final Parser PARSER = Parser.builder()
      .extensions(EXTENSIONS)
      .build();
  private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
      .extensions(EXTENSIONS)
      .nodeRendererFactory(FileRefRenderer::new)
      .escapeHtml(true)
      .sanitizeUrls(true)
      .build();

  private MarkdownService() {
  }

  static String render(String markdown) {
    if (markdown == null || markdown.isBlank()) return "";
    return RENDERER.render(PARSER.parse(markdown));
  }

  static String render(String markdown, Path workspace) {
    return render(markdown, FileLinks.forWorkspace(workspace));
  }

  static String render(String markdown, FileLinks links) {
    if (markdown == null || markdown.isBlank()) return "";
    Node document = PARSER.parse(markdown);
    if (links != null) linkify(document, links, new int[] {MAX_CANDIDATES});
    return RENDERER.render(document);
  }

  /** 一次请求内共用的文件存在性判断。只看路径规则，不触发敏感读取确认。 */
  static final class FileLinks {
    private final Path root;
    private final PathRuleService rules;
    private final Map<String, String> cache = new HashMap<>();

    private FileLinks(Path root) {
      this.root = root;
      this.rules = PathRuleService.defaultFor(root);
      rules.reload(root);
    }

    static FileLinks forWorkspace(Path workspace) {
      if (workspace == null || !Files.isDirectory(workspace)) return null;
      return new FileLinks(CanonicalPath.resolve(workspace));
    }

    String resolve(String raw) {
      return cache.computeIfAbsent(raw, key -> {
        String relative = WorkspaceRelativePath.normalize(root, key);
        if (relative.isEmpty()) return "";
        Path file = root.resolve(relative);
        return Files.isRegularFile(file) && rules.decide(root, file).allowed() ? relative : "";
      });
    }
  }

  private static void linkify(Node parent, FileLinks links, int[] budget) {
    Node node = parent.getFirstChild();
    while (node != null && budget[0] > 0) {
      Node next = node.getNext();
      if (node instanceof Text text) linkifyText(text, links, budget);
      else if (node instanceof Code code) linkifyCode(code, links, budget);
      else if (!(node instanceof Link) && !(node instanceof Image)) linkify(node, links, budget);
      node = next;
    }
  }

  private static void linkifyCode(Code code, FileLinks links, int[] budget) {
    String literal = code.getLiteral();
    var candidates = EvidenceChecker.findPathCandidates(literal);
    // 行内代码只在整体就是一个路径时链接化。
    if (candidates.size() != 1) return;
    var candidate = candidates.getFirst();
    if (candidate.start() != 0 || candidate.end() != literal.length()) return;
    budget[0]--;
    String path = links.resolve(candidate.path());
    if (path.isEmpty()) return;
    FileRef ref = new FileRef(path, candidate.line());
    code.insertBefore(ref);
    ref.appendChild(code);
  }

  private static void linkifyText(Text text, FileLinks links, int[] budget) {
    String literal = text.getLiteral();
    int done = 0;
    for (var candidate : EvidenceChecker.findPathCandidates(literal)) {
      if (budget[0]-- <= 0) break;
      String path = links.resolve(candidate.path());
      if (path.isEmpty()) continue;
      if (candidate.start() > done) text.insertBefore(new Text(literal.substring(done, candidate.start())));
      FileRef ref = new FileRef(path, candidate.line());
      ref.appendChild(new Text(literal.substring(candidate.start(), candidate.end())));
      text.insertBefore(ref);
      done = candidate.end();
    }
    if (done == 0) return;
    if (done < literal.length()) text.setLiteral(literal.substring(done));
    else text.unlink();
  }

  private static final class FileRef extends CustomNode {
    final String path;
    final int line;

    FileRef(String path, int line) {
      this.path = path;
      this.line = line;
    }
  }

  private record FileRefRenderer(HtmlNodeRendererContext context) implements NodeRenderer {
    @Override
    public Set<Class<? extends Node>> getNodeTypes() {
      return Set.of(FileRef.class);
    }

    @Override
    public void render(Node node) {
      FileRef ref = (FileRef) node;
      Map<String, String> attributes = new LinkedHashMap<>();
      attributes.put("class", "file-ref");
      attributes.put("data-path", ref.path);
      if (ref.line > 0) attributes.put("data-line", Integer.toString(ref.line));
      context.getWriter().tag("a", attributes);
      for (Node child = node.getFirstChild(); child != null; child = child.getNext()) context.render(child);
      context.getWriter().tag("/a");
    }
  }
}
