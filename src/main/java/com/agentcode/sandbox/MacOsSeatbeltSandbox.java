package com.agentcode.sandbox;

import com.agentcode.fs.CanonicalPath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * macOS Seatbelt 隔离。通过系统自带的 {@code sandbox-exec} 加载本次 profile。
 *
 * <p>找不到 {@code sandbox-exec} 或 profile 无法加载时失败关闭，不回退到未隔离执行。
 */
public final class MacOsSeatbeltSandbox implements CommandSandbox {
  private static final Path SANDBOX_EXEC = Path.of("/usr/bin/sandbox-exec");

  @Override
  public SandboxStatus status() {
    return Files.isExecutable(SANDBOX_EXEC) ? SandboxStatus.ofIsolated() : SandboxStatus.ofUnisolated();
  }

  @Override
  public Process start(SandboxRequest request) throws IOException {
    if (!Files.isExecutable(SANDBOX_EXEC)) {
      throw new IOException("隔离失败：找不到 sandbox-exec，命令未执行。");
    }
    Path workspace = CanonicalPath.resolve(request.workspaceRoot());
    Path commandTemp = Files.createTempDirectory("agentcode-cmd-");
    Path profile = Files.createTempFile("agentcode-seatbelt-", ".sb");
    try {
      Files.writeString(profile, profileFor(workspace, request, commandTemp), StandardCharsets.UTF_8);
      List<String> command = new ArrayList<>();
      command.add(SANDBOX_EXEC.toString());
      command.add("-f");
      command.add(profile.toString());
      command.addAll(request.command());
      ProcessBuilder builder = new ProcessBuilder(command)
          .directory(workspace.toFile())
          .redirectErrorStream(true);
      // 只把本次临时目录交给命令，避免继续写整个系统 /tmp。
      String temp = commandTemp.toString();
      builder.environment().put("TMPDIR", temp);
      builder.environment().put("TMP", temp);
      builder.environment().put("TEMP", temp);
      Process process = builder.start();
      process.onExit().thenRun(() -> {
        deleteQuietly(profile);
        deleteQuietly(commandTemp);
      });
      return process;
    } catch (IOException error) {
      deleteQuietly(profile);
      deleteQuietly(commandTemp);
      throw new IOException("隔离失败：" + error.getMessage(), error);
    }
  }

  static String profileFor(Path workspace, SandboxRequest request, Path commandTemp) {
    Path home = CanonicalPath.resolve(Path.of(System.getProperty("user.home")));
    StringBuilder profile = new StringBuilder();
    profile.append("(version 1)\n");
    profile.append("(allow default)\n");
    if (!request.allowNetwork()) {
      // 默认关闭出网。本机回环绑定仍放开，否则本地健康检查服务无法启动。
      profile.append("(deny network*)\n");
      profile.append("(allow network-bind (local ip))\n");
      profile.append("(allow network-inbound (local ip))\n");
    }
    profile.append("(deny file-write*)\n");
    // 计划或只读下的钩子不得改工作区文件；命令临时目录仍可写，避免解释器无法启动。
    if (request.allowWorkspaceWrite()) {
      allowWrite(profile, workspace);
    }
    allowWrite(profile, commandTemp);
    allowWrite(profile, Path.of("/dev"));
    allowWrite(profile, home.resolve(".m2/repository"));
    allowWrite(profile, home.resolve(".gradle/caches"));
    allowWrite(profile, home.resolve(".gradle/daemon"));
    allowWrite(profile, home.resolve(".gradle/wrapper"));
    allowWrite(profile, home.resolve(".npm"));
    allowWrite(profile, home.resolve(".cache"));
    for (Path extra : request.extraWritablePaths()) {
      allowWrite(profile, extra);
    }
    // 工作区默认可写之后，敏感文件仍禁止改写，避免解释器绕过文件工具的写入拒绝。
    denySecretWrites(profile);
    denyOrdinaryHomeReads(profile, home, workspace, commandTemp);
    denySecretReads(profile);
    for (Path secret : request.allowedSecretReads()) {
      allowRead(profile, secret);
    }
    return profile.toString();
  }

  private static void denyOrdinaryHomeReads(StringBuilder profile, Path home, Path workspace, Path commandTemp) {
    // 家目录普通文件默认不可读。工作区、本次临时目录、构建缓存和 Maven / Gradle 用户配置再单独放开。
    profile.append("(deny file-read-data (subpath \"").append(escape(home)).append("\"))\n");
    allowRead(profile, workspace);
    allowRead(profile, commandTemp);
    allowRead(profile, home.resolve(".m2"));
    allowRead(profile, home.resolve(".gradle"));
    allowRead(profile, home.resolve(".npm"));
    allowRead(profile, home.resolve(".cache"));
    allowRead(profile, Path.of(System.getProperty("java.home", "")));
    String classPath = System.getProperty("java.class.path", "");
    for (String entry : classPath.split(java.io.File.pathSeparator)) {
      if (entry == null || entry.isBlank()) continue;
      Path path = Path.of(entry);
      allowRead(profile, Files.isRegularFile(path) && path.getParent() != null ? path.getParent() : path);
    }
  }

  private static void allowRead(StringBuilder profile, Path path) {
    if (path == null) return;
    Path resolved = CanonicalPath.resolve(path);
    profile.append("(allow file-read-data (subpath \"").append(escape(resolved)).append("\"))\n");
    profile.append("(allow file-read-data (literal \"").append(escape(resolved)).append("\"))\n");
  }

  private static void allowWrite(StringBuilder profile, Path path) {
    if (path == null) return;
    Path resolved = CanonicalPath.resolve(path);
    profile.append("(allow file-write* (subpath \"").append(escape(resolved)).append("\"))\n");
    profile.append("(allow file-write* (literal \"").append(escape(resolved)).append("\"))\n");
  }

  private static void denySecretReads(StringBuilder profile) {
    denySecret(profile, "file-read-data");
  }

  private static void denySecretWrites(StringBuilder profile) {
    denySecret(profile, "file-write*");
  }

  private static void denySecret(StringBuilder profile, String operation) {
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.env$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.env\\.local$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.env\\.development$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.env\\.production$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.env\\.test$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/id_rsa$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/id_ed25519$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/id_ecdsa$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.npmrc$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.pypirc$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/\\.netrc$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/credentials$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/secrets$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"/kubeconfig$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"\\.pem$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"\\.key$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"\\.p12$\"))\n");
    profile.append("(deny ").append(operation).append(" (regex #\"\\.keystore$\"))\n");
  }

  private static String escape(Path path) {
    return path.toString().replace("\\", "\\\\").replace("\"", "\\\"");
  }

  private static void deleteQuietly(Path path) {
    if (path == null) return;
    try {
      if (Files.isDirectory(path)) {
        try (var walk = Files.walk(path)) {
          walk.sorted(Comparator.reverseOrder()).forEach(item -> {
            try {
              Files.deleteIfExists(item);
            } catch (IOException ignored) {
              // 临时目录删除失败不影响命令结果。
            }
          });
        }
      } else {
        Files.deleteIfExists(path);
      }
    } catch (IOException ignored) {
      // 临时 profile 或本次临时目录删除失败不影响命令结果。
    }
  }
}
