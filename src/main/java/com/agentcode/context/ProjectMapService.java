package com.agentcode.context;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 生成和当前任务相关的项目地图。
 *
 * <p>地图是阅读导航，不替代读文件。超预算时只保留相关部分，并标明已裁剪。
 */
public final class ProjectMapService {
  static final int TOKEN_BUDGET = 1500;
  public static final String TRIM_MARK = "项目地图已按当前任务裁剪";

  private final RepoMapService repoMapService;

  public ProjectMapService(RepoMapService repoMapService) {
    this.repoMapService = repoMapService;
  }

  public ProjectMapSnapshot snapshot(Path cwd, String taskText) {
    if (cwd == null) return new ProjectMapSnapshot("", false, true);
    try {
      Path root = CanonicalPath.resolve(cwd);
      StringBuilder text = new StringBuilder();
      text.append("相关模块：\n");
      List<String> modules = topLevel(root);
      for (String module : modules) text.append("- ").append(module).append('\n');
      text.append("主要入口：\n");
      for (String entry : entries(root)) text.append("- ").append(entry).append('\n');
      text.append("关键约定：\n");
      for (String rule : conventions(root)) text.append("- ").append(rule).append('\n');
      text.append("建议先读：\n");
      for (String path : suggested(root, modules)) text.append("- ").append(path).append('\n');
      if (repoMapService != null) {
        RepoMapSnapshot repo = repoMapService.snapshot(root, new RepoMapRankHint(taskText, List.of()));
        if (repo != null && !repo.failed() && repo.text() != null && !repo.text().isBlank()) {
          text.append("结构摘要：\n").append(repo.text().trim()).append('\n');
        }
      }
      String full = text.toString().trim();
      if (TokenEstimator.estimateText(full) <= TOKEN_BUDGET) {
        return new ProjectMapSnapshot(full, false, false);
      }
      String trimmed = trim(full, taskText);
      return new ProjectMapSnapshot(trimmed + "\n" + TRIM_MARK, true, false);
    } catch (Exception error) {
      return new ProjectMapSnapshot("", false, true);
    }
  }

  public boolean shouldBuild(Path cwd, String taskText, boolean deliveryActive) {
    if (deliveryActive) return true;
    String text = taskText == null ? "" : taskText;
    if (text.contains("大型项目") || text.contains("跨模块") || text.contains("理解这个项目")) return true;
    return mentionsTwoTopLevelDirs(cwd, text);
  }

  /** 本轮用户输入同时出现两个及以上已有顶层目录名时，视为跨模块日常任务。 */
  static boolean mentionsTwoTopLevelDirs(Path cwd, String taskText) {
    if (cwd == null || taskText == null || taskText.isBlank()) return false;
    try {
      int hits = 0;
      for (String module : topLevel(CanonicalPath.resolve(cwd))) {
        String name = module.endsWith("/") ? module.substring(0, module.length() - 1) : module;
        if (name.isBlank()) continue;
        if (taskText.contains(name)) hits++;
        if (hits >= 2) return true;
      }
      return false;
    } catch (Exception ignored) {
      return false;
    }
  }

  private static List<String> topLevel(Path root) throws Exception {
    List<String> names = new ArrayList<>();
    try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
      for (Path path : stream) {
        String name = path.getFileName().toString();
        if (name.startsWith(".")) continue;
        names.add(Files.isDirectory(path) ? name + "/" : name);
      }
    }
    names.sort(String::compareTo);
    return names;
  }

  private static List<String> entries(Path root) {
    List<String> entries = new ArrayList<>();
    for (String name : List.of("pom.xml", "package.json", "README.md", "AGENTS.md", "CLAUDE.md")) {
      if (Files.exists(root.resolve(name))) entries.add(name);
    }
    return entries;
  }

  private static List<String> conventions(Path root) {
    List<String> rules = new ArrayList<>();
    if (Files.exists(root.resolve("AGENTS.md"))) rules.add("AGENTS.md");
    if (Files.exists(root.resolve("CLAUDE.md"))) rules.add("CLAUDE.md");
    if (Files.isDirectory(root.resolve("instruction"))) rules.add("instruction/");
    return rules;
  }

  private static List<String> suggested(Path root, List<String> modules) {
    List<String> paths = new ArrayList<>();
    for (String module : modules) {
      if (module.endsWith("/")) paths.add(module);
      if (paths.size() >= 8) break;
    }
    if (Files.exists(root.resolve("README.md"))) paths.add(0, "README.md");
    return paths;
  }

  private static String trim(String full, String taskText) {
    String[] lines = full.split("\n");
    StringBuilder kept = new StringBuilder();
    String hint = taskText == null ? "" : taskText.toLowerCase();
    for (String line : lines) {
      if (kept.length() == 0 || hint.isBlank() || line.toLowerCase().contains(hint) || line.startsWith("相关")
          || line.startsWith("主要") || line.startsWith("关键") || line.startsWith("建议")
          || TokenEstimator.estimateText(kept.toString()) < TOKEN_BUDGET / 2) {
        kept.append(line).append('\n');
      }
      if (TokenEstimator.estimateText(kept.toString()) >= TOKEN_BUDGET) break;
    }
    return kept.toString().trim();
  }
}
