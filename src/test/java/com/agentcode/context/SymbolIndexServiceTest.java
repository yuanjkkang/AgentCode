package com.agentcode.context;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SymbolIndexServiceTest {
  @Test
  void t1ListsJavaTypesMethodsAndPaths() throws Exception {
    Path cwd = sampleRepo();
    SymbolIndexSnapshot snapshot = new SymbolIndexService().snapshot(cwd);
    assertFalse(snapshot.failed(), snapshot.failure());
    assertTrue(snapshot.records().stream().anyMatch(record ->
        "Greeter".equals(record.name()) && record.path().endsWith("Greeter.java")), snapshot.records().toString());
    assertTrue(snapshot.records().stream().anyMatch(record ->
        "greet".equals(record.name()) && record.path().endsWith("Greeter.java")), snapshot.records().toString());
  }

  @Test
  void t2SeesRewrittenSignatureAfterChange() throws Exception {
    Path cwd = sampleRepo();
    SymbolIndexService service = new SymbolIndexService();
    service.snapshot(cwd);
    Path source = cwd.resolve("src/main/java/com/demo/Greeter.java");
    Files.writeString(source, """
        package com.demo;

        public class Greeter {
          public String welcome(String name) {
            return "hello " + name;
          }
        }
        """);
    SymbolQueryResult result = service.findDefinition(cwd, "welcome", null);
    assertFalse(result.failed(), result.message());
    assertTrue(result.hits().stream().anyMatch(hit -> "welcome".equals(hit.name())), result.hits().toString());
    SymbolQueryResult old = service.findDefinition(cwd, "greet", null);
    assertTrue(old.hits().isEmpty(), old.hits().toString());
  }

  @Test
  void t3SensitiveFilesStayOutOfIndex() throws Exception {
    Path cwd = sampleRepo();
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=abc");
    SymbolIndexSnapshot snapshot = new SymbolIndexService().snapshot(cwd);
    assertFalse(snapshot.failed(), snapshot.failure());
    assertTrue(snapshot.records().stream().noneMatch(record -> record.path().contains(".env")),
        snapshot.records().toString());
  }

  @Test
  void t4BrokenIgnoreFileFailsClosed() throws Exception {
    Path cwd = sampleRepo();
    Files.writeString(cwd.resolve(".agentcodeignore"), "ok-rule\n[\n");
    SymbolIndexSnapshot snapshot = new SymbolIndexService().snapshot(cwd);
    assertTrue(snapshot.failed());
    assertTrue(snapshot.records().isEmpty());
  }

  private static Path sampleRepo() throws Exception {
    Path cwd = Files.createTempDirectory("p9-index");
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
    Path other = cwd.resolve("src/main/java/com/demo/Caller.java");
    Files.writeString(other, """
        package com.demo;

        public class Caller {
          public String call(Greeter greeter) {
            return greeter.greet("a");
          }
        }
        """);
    return cwd;
  }
}
