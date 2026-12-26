package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 只根据当前执行工作区根目录推断验证命令。
 *
 * <p>不向上查找父仓库。同时命中两类及以上时不自动跑。
 */
public final class VerifyCommandResolver {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private VerifyCommandResolver() {
  }

  public static VerifyResolveResult resolve(Path executionCwd) {
    if (executionCwd == null) return VerifyResolveResult.none();
    try {
      Path root = CanonicalPath.resolve(executionCwd);
      List<VerifyCommand> hits = new ArrayList<>();
      maven(root).ifPresent(hits::add);
      gradle(root).ifPresent(hits::add);
      node(root).ifPresent(hits::add);
      if (Files.isRegularFile(root.resolve("go.mod"))) {
        hits.add(new VerifyCommand("go test ./...", "go test ./..."));
      }
      if (Files.isRegularFile(root.resolve("Cargo.toml"))) {
        hits.add(new VerifyCommand("cargo test", "cargo test"));
      }
      if (pytest(root)) {
        hits.add(new VerifyCommand("pytest", "pytest"));
      }
      if (hits.isEmpty()) return VerifyResolveResult.none();
      if (hits.size() > 1) return VerifyResolveResult.ambiguous();
      return VerifyResolveResult.unique(hits.getFirst());
    } catch (Exception ignored) {
      return VerifyResolveResult.none();
    }
  }

  private static java.util.Optional<VerifyCommand> maven(Path root) {
    if (!Files.isRegularFile(root.resolve("pom.xml"))) return java.util.Optional.empty();
    if (windows()) {
      if (Files.isRegularFile(root.resolve("mvnw.cmd"))) {
        return java.util.Optional.of(new VerifyCommand("mvnw.cmd test", "mvnw.cmd test"));
      }
    } else if (Files.isRegularFile(root.resolve("mvnw"))) {
      return java.util.Optional.of(new VerifyCommand("./mvnw test", "./mvnw test"));
    }
    return java.util.Optional.of(new VerifyCommand("mvn test", "mvn test"));
  }

  private static java.util.Optional<VerifyCommand> gradle(Path root) {
    if (!Files.isRegularFile(root.resolve("build.gradle"))
        && !Files.isRegularFile(root.resolve("build.gradle.kts"))) {
      return java.util.Optional.empty();
    }
    if (windows()) {
      if (Files.isRegularFile(root.resolve("gradlew.bat"))) {
        return java.util.Optional.of(new VerifyCommand("gradlew.bat test", "gradlew.bat test"));
      }
    } else if (Files.isRegularFile(root.resolve("gradlew"))) {
      return java.util.Optional.of(new VerifyCommand("./gradlew test", "./gradlew test"));
    }
    return java.util.Optional.of(new VerifyCommand("gradle test", "gradle test"));
  }

  private static java.util.Optional<VerifyCommand> node(Path root) {
    Path packageJson = root.resolve("package.json");
    if (!Files.isRegularFile(packageJson)) return java.util.Optional.empty();
    try {
      JsonNode rootNode = MAPPER.readTree(Files.readString(packageJson));
      String script = rootNode.path("scripts").path("test").asText("");
      if (script == null || script.isBlank()) return java.util.Optional.empty();
    } catch (Exception ignored) {
      return java.util.Optional.empty();
    }
    if (Files.isRegularFile(root.resolve("pnpm-lock.yaml"))) {
      return java.util.Optional.of(new VerifyCommand("pnpm test", "pnpm test"));
    }
    if (Files.isRegularFile(root.resolve("yarn.lock"))) {
      return java.util.Optional.of(new VerifyCommand("yarn test", "yarn test"));
    }
    return java.util.Optional.of(new VerifyCommand("npm test", "npm test"));
  }

  private static boolean pytest(Path root) {
    if (Files.isRegularFile(root.resolve("pytest.ini"))) return true;
    Path pyproject = root.resolve("pyproject.toml");
    if (!Files.isRegularFile(pyproject)) return false;
    try {
      return Files.readString(pyproject).contains("[tool.pytest");
    } catch (Exception ignored) {
      return false;
    }
  }

  private static boolean windows() {
    return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
  }
}
