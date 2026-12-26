package com.agentcode.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 检测已停用的旧产品名字。只判断目录和环境变量是否存在，不读取配置内容或 Token。
 */
public final class LegacyNameNotice {
  private LegacyNameNotice() {
  }

  /** 检测用户目录、项目目录、忽略文件和旧环境变量。失败时返回空串，不阻断启动。 */
  public static String detect(Path cwd) {
    return detect(cwd, cwd);
  }

  /**
   * 检测启动工作区和当前执行工作区。两者不同时都检查项目级旧名字。
   */
  public static String detect(Path startupCwd, Path executionCwd) {
    try {
      List<String> hits = new ArrayList<>();
      Path userOld = Path.of(System.getProperty("user.home"), ".codeauto");
      if (Files.exists(userOld)) hits.add("~/.codeauto");
      addProjectHits(hits, startupCwd);
      if (executionCwd != null && startupCwd != null
          && !startupCwd.toAbsolutePath().normalize().equals(executionCwd.toAbsolutePath().normalize())) {
        addProjectHits(hits, executionCwd);
      }
      for (Map.Entry<String, String> entry : System.getenv().entrySet()) {
        String name = entry.getKey();
        if (name != null && name.startsWith("CODEAUTO_")) hits.add(name);
      }
      if (hits.isEmpty()) return "";
      return "检测到已停用的旧名字：" + String.join("、", hits)
          + "。当前版本不再读取这些位置。如需沿用，请将 ~/.codeauto 改为 ~/.agentcode，"
          + "项目 .codeauto/ 改为 .agentcode/，.codeautoignore 改为 .agentcodeignore，"
          + "并把 CODEAUTO_* 改为 AGENTCODE_*。";
    } catch (Exception ignored) {
      return "";
    }
  }

  private static void addProjectHits(List<String> hits, Path cwd) {
    if (cwd == null) return;
    Path root = cwd.toAbsolutePath().normalize();
    if (Files.exists(root.resolve(".codeauto"))) hits.add(root.resolve(".codeauto").toString());
    if (Files.exists(root.resolve(".codeautoignore"))) hits.add(root.resolve(".codeautoignore").toString());
  }
}
