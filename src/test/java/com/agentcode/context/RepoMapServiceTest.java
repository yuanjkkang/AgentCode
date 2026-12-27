package com.agentcode.context;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepoMapServiceTest {
  @Test
  void javaSnapshotIncludesPackageTypeAndSignatureWithoutBodyOrSecrets() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-repomap-java");
    Path source = cwd.resolve("src/main/java/com/demo/Greeter.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
        package com.demo;

        public class Greeter {
          public String greet(String name) {
            return "hello " + name;
          }
        }
        """);
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=abc");

    RepoMapSnapshot snapshot = new RepoMapService().snapshot(cwd);

    assertFalse(snapshot.failed(), snapshot.text());
    assertTrue(snapshot.text().contains("com.demo"), snapshot.text());
    assertTrue(snapshot.text().contains("Greeter"), snapshot.text());
    assertTrue(snapshot.text().contains("greet"), snapshot.text());
    assertFalse(snapshot.text().contains("hello "), snapshot.text());
    assertFalse(snapshot.text().contains(".env"), snapshot.text());
    assertFalse(snapshot.text().contains("SECRET_TOKEN"), snapshot.text());
  }

  @Test
  void snapshotSeesRewrittenSignatureEvenWhenFileSizeStaysTheSame() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-repomap-rewrite");
    Path source = cwd.resolve("Greeter.java");
    Files.writeString(source, """
        package com.demo;
        public class Greeter {
          public String greet(String name) { return name; }
        }
        """);
    RepoMapService service = new RepoMapService();
    assertTrue(service.snapshot(cwd).text().contains("greet"));

    Files.writeString(source, """
        package com.demo;
        public class Greeter {
          public String hello(String name) { return name; }
        }
        """);
    String rewritten = service.snapshot(cwd).text();
    assertTrue(rewritten.contains("hello"), rewritten);
    assertFalse(rewritten.contains("greet"), rewritten);
  }

  @Test
  void leftoverLegacySourceFileEntersRepoMap() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-repomap-legacy");
    Path source = cwd.resolve(".codeauto/LegacyGreeter.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
        package com.legacy;
        public class LegacyGreeter {
          public String greet(String name) { return name; }
        }
        """);

    RepoMapSnapshot snapshot = new RepoMapService().snapshot(cwd);

    assertFalse(snapshot.failed(), snapshot.text());
    assertTrue(snapshot.text().contains("LegacyGreeter"), snapshot.text());
    assertTrue(snapshot.text().contains(".codeauto/LegacyGreeter.java")
        || snapshot.text().contains("com.legacy"), snapshot.text());
  }
}

