package com.agentcode.delivery;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析交付文档目录、任务短名和当前阶段文件。
 *
 * <p>不把交付文档写进 {@code .agentcode/}。路径比较走 {@link CanonicalPath}。
 */
public final class DeliveryDocLocator {
  private static final Pattern DESIGN_DIR = Pattern.compile("(?im)^\\s*(?:设计目录：|designDir:)\\s*(\\S+)\\s*$");

  private DeliveryDocLocator() {
  }

  public static Path resolveRoot(Path cwd, String taskShortName) {
    Path root = cwd == null ? Path.of(".") : cwd;
    Path specified = specifiedDesignDir(root);
    if (specified != null) return specified.resolve(taskShortName);
    if (Files.isDirectory(root.resolve("instruction"))) {
      return root.resolve("instruction").resolve(taskShortName);
    }
    return root.resolve("docs").resolve("delivery").resolve(taskShortName);
  }

  public static String fileName(DeliveryStage stage) {
    if (stage == null) return "notes.md";
    return switch (stage) {
      case MRD -> "mrd.md";
      case PRD -> "prd.md";
      case PRODUCT_DESIGN -> "product-design.md";
      case TECHNICAL_DESIGN -> "technical-design.md";
      case ACCEPT -> "acceptance.md";
      default -> "notes.md";
    };
  }

  public static String shortName(String requested, String goal, Path cwd) {
    String raw = requested == null || requested.isBlank() ? goal : requested;
    String cleaned = sanitize(raw);
    if (cleaned.isBlank()) cleaned = "delivery";
    Path parent = resolveRoot(cwd, "x").getParent();
    String candidate = cleaned;
    int suffix = 2;
    while (parent != null && Files.exists(parent.resolve(candidate))) {
      candidate = cleaned + "-" + suffix;
      suffix++;
    }
    return candidate;
  }

  static String sanitize(String raw) {
    if (raw == null) return "";
    String value = raw.trim().replaceAll("[\\\\/]+", "-");
    value = value.replaceAll("[^\\p{IsHan}A-Za-z0-9-]+", "-");
    value = value.replaceAll("-{2,}", "-").replaceAll("^-|-$", "");
    if (value.length() > 32) value = value.substring(0, 32).replaceAll("-$", "");
    return value.toLowerCase(Locale.ROOT);
  }

  private static Path specifiedDesignDir(Path cwd) {
    for (String name : new String[] {"AGENTS.md", "CLAUDE.md"}) {
      Path file = cwd.resolve(name);
      if (!Files.isRegularFile(file)) continue;
      try {
        Matcher matcher = DESIGN_DIR.matcher(Files.readString(file));
        if (!matcher.find()) continue;
        Path resolved = CanonicalPath.resolve(cwd.resolve(matcher.group(1)));
        Path root = CanonicalPath.resolve(cwd);
        if (resolved.startsWith(root)) return resolved;
      } catch (Exception ignored) {
        // 无法解析时忽略该指定，改走后面的目录规则。
      }
    }
    return null;
  }
}
