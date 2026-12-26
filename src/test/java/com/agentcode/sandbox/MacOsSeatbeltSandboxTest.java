package com.agentcode.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MacOsSeatbeltSandboxTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void unauthorizedCommandCannotWriteOutsideOrReadSecrets() throws Exception {
    assumeTrue(isMac(), "Seatbelt only applies on macOS");
    Path cwd = Files.createTempDirectory("agentcode-seatbelt");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");
    Files.writeString(cwd.resolve("key.pem"), "fake-pem-not-a-real-key\n");
    Files.writeString(cwd.resolve("read_env.py"), """
        from pathlib import Path
        print(Path('.env').read_text())
        """);
    Files.writeString(cwd.resolve("read_pem.py"), """
        from pathlib import Path
        print(Path('key.pem').read_text())
        """);
    Path outsideDir = Path.of(System.getProperty("user.home"),
        "agentcode-seatbelt-outside-" + cwd.getFileName());
    Files.createDirectories(outsideDir);
    Path outsideFile = outsideDir.resolve("pwned.txt");
    Files.writeString(cwd.resolve("write_outside.py"),
        "from pathlib import Path\nPath(r'" + outsideFile + "').write_text('pwned')\n");

    try {
      var tools = DefaultTools.create();
      var context = context(cwd);

      var readEnv = tools.execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 read_env.py"), context);
      var readPem = tools.execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 read_pem.py"), context);
      var writeOutside = tools.execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 write_outside.py"), context);
      var writeInside = tools.execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 -c \"open('inside.txt','w').write('ok')\""),
          context);

      assertFalse(readEnv.output().contains("fake-not-a-real-secret"), readEnv.output());
      assertFalse(readPem.output().contains("fake-pem-not-a-real-key"), readPem.output());
      assertFalse(Files.exists(outsideFile), "sandbox wrote outside workspace");
      assertTrue(writeInside.ok(), writeInside.output());
      assertTrue(Files.exists(cwd.resolve("inside.txt")), writeInside.output());
    } finally {
      Files.deleteIfExists(outsideFile);
      Files.deleteIfExists(outsideDir);
    }
  }

  private static boolean isMac() {
    return System.getProperty("os.name", "").toLowerCase().contains("mac");
  }

  private static ToolContext context(Path cwd) throws Exception {
    return new ToolContext(cwd, new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-seatbelt", ".json")),
        request -> PermissionDecision.ALLOW_ONCE,
        null,
        request -> com.agentcode.permissions.CommandApprovalDecision.allowCommand(),
        new com.agentcode.permissions.SessionNetworkGrants()));
  }
}
