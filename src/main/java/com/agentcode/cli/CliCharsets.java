package com.agentcode.cli;

import java.io.Console;
import java.nio.charset.Charset;

/**
 * 选择 CLI 标准输入字符集。
 * 显式覆盖优先，其次是控制台字符集，再次是本地编码。
 */
final class CliCharsets {
  private CliCharsets() {
  }

  static Charset stdinCharset() {
    Charset explicit = charset(System.getProperty("agentcode.cli.charset"));
    if (explicit != null) return explicit;
    explicit = charset(System.getenv("AGENTCODE_CLI_CHARSET"));
    if (explicit != null) return explicit;
    Console console = System.console();
    if (console != null) return console.charset();
    explicit = charset(System.getProperty("native.encoding"));
    return explicit == null ? Charset.defaultCharset() : explicit;
  }

  private static Charset charset(String name) {
    if (name == null || name.isBlank()) return null;
    try {
      return Charset.forName(name.trim());
    } catch (Exception ignored) {
      return null;
    }
  }
}
