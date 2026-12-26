package com.agentcode.mcp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 一台 MCP 服务器的合并后配置。stdio 进程的工作目录由执行工作区写入。 */
public record McpServerConfig(
    String name,
    String command,
    List<String> args,
    String protocol,
    Map<String, String> env,
    String url,
    Path workingDirectory
) {
  public McpServerConfig(String name, String command, List<String> args) {
    this(name, command, args, "auto");
  }

  public McpServerConfig(String name, String command, List<String> args, String protocol) {
    this(name, command, args, protocol, Map.of(), "");
  }

  public McpServerConfig(String name, String command, List<String> args, String protocol, Map<String, String> env) {
    this(name, command, args, protocol, env, "");
  }

  public McpServerConfig(
      String name,
      String command,
      List<String> args,
      String protocol,
      Map<String, String> env,
      String url
  ) {
    this(name, command, args, protocol, env, url, null);
  }

  public boolean isHttp() {
    return url != null && !url.isBlank();
  }

  /** 协议回退时保留工作目录和环境变量。 */
  public McpServerConfig withProtocol(String nextProtocol) {
    return new McpServerConfig(name, command, args, nextProtocol, env, url, workingDirectory);
  }

  /** 把 stdio 进程绑到当前执行工作区。 */
  public McpServerConfig withWorkingDirectory(Path nextWorkingDirectory) {
    return new McpServerConfig(name, command, args, protocol, env, url, nextWorkingDirectory);
  }
}
