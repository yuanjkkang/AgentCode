package com.agentcode.cli;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JFileChooser;
import javax.swing.filechooser.FileSystemView;

/**
 * 解析 AgentCode 进程的工作目录。
 *
 * <p>参数覆盖、文件夹选择和打包后的 {@code bin/} 布局都会返回
 * {@link CanonicalPath} 解析后的路径，保证后续权限检查比较的是同一真实路径。
 */
final class WorkspacePaths {
  private WorkspacePaths() {
  }

  static Path resolveWorkingDirectory(String cwdOverride, boolean chooseFolder) {
    if (cwdOverride != null && !cwdOverride.isBlank()) {
      Path custom = CanonicalPath.resolve(Path.of(cwdOverride));
      if (Files.isDirectory(custom)) return custom;
      System.err.println("Warning: --cwd directory not found, using current directory: " + custom);
    }
    Path current = CanonicalPath.resolve(Path.of(""));
    if (chooseFolder) {
      Path selected = chooseFolder(current);
      if (selected != null) return selected;
      System.out.println("未选择工作区，使用当前目录：" + current);
    }
    return projectRootForBundledBin(current);
  }

  static Path chooseFolder(Path initial) {
    if (java.awt.GraphicsEnvironment.isHeadless()) return initial;
    JFileChooser chooser = new JFileChooser(initial.toFile(), FileSystemView.getFileSystemView());
    chooser.setDialogTitle("选择 AgentCode 工作区");
    chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
    chooser.setAcceptAllFileFilterUsed(false);
    int result = chooser.showOpenDialog(null);
    if (result != JFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) return null;
    return CanonicalPath.resolve(chooser.getSelectedFile().toPath());
  }

  static Path projectRootForBundledBin(Path current) {
    if (current == null) return CanonicalPath.resolve(Path.of(""));
    Path normalized = CanonicalPath.resolve(current);
    Path fileName = normalized.getFileName();
    Path parent = normalized.getParent();
    if (fileName != null
        && "bin".equalsIgnoreCase(fileName.toString())
        && parent != null
        && Files.isRegularFile(parent.resolve("pom.xml"))
        && Files.isDirectory(parent.resolve("src").resolve("main").resolve("java").resolve("com").resolve("agentcode"))) {
      return CanonicalPath.resolve(parent);
    }
    return normalized;
  }
}
