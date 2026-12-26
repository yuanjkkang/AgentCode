package com.agentcode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadFileMediaTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  /** 1x1 PNG，用于确认工具结果不把二进制写进对话。 */
  private static final byte[] PNG_1X1 = new byte[] {
      (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D,
      0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
      0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte) 0xC4, (byte) 0x89, 0x00, 0x00,
      0x00, 0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, (byte) 0x9C, 0x63, 0x00, 0x01, 0x00,
      0x00, 0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, (byte) 0xB4, 0x00, 0x00, 0x00, 0x00,
      0x49, 0x45, 0x4E, 0x44, (byte) 0xAE, 0x42, 0x60, (byte) 0x82
  };
  private static final String TEXT_PDF = """
      %PDF-1.1
      1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
      2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
      3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >> endobj
      4 0 obj << /Length 44 >> stream
      BT /F1 12 Tf 10 100 Td (Hello PDF) Tj ET
      endstream endobj
      5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj
      xref
      0 6
      0000000000 65535 f 
      0000000009 00000 n 
      0000000058 00000 n 
      0000000115 0 n 
      0000000244 00000 n 
      0000000338 00000 n 
      trailer << /Size 6 /Root 1 0 R >>
      startxref
      406
      %%EOF
      """;

  @Test
  void pngReadKeepsMetadataAndDoesNotDumpBinary() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-png");
    Files.write(cwd.resolve("notes.png"), PNG_1X1);
    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "notes.png"),
        allowing(cwd).withSupportsImages(true));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("notes.png"), result.output());
    assertTrue(result.output().contains("image/png"), result.output());
    assertFalse(result.output().contains("PNG"), result.output());
    assertFalse(result.attachments().isEmpty(), "能看图时应带上图片附件");
  }

  @Test
  void modelWithoutImagesGetsCapabilityError() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-png-no-vision");
    Files.write(cwd.resolve("notes.png"), PNG_1X1);
    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "notes.png"),
        allowing(cwd));

    assertFalse(result.ok(), result.output());
    assertTrue(result.output().contains("当前模型不能看图"), result.output());
    assertFalse(result.output().contains("损坏"), result.output());
    assertTrue(result.attachments().isEmpty(), result.output());
  }

  @Test
  void textPdfReturnsExtractedNumberedLines() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-pdf");
    Files.writeString(cwd.resolve("notes.pdf"), TEXT_PDF);
    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "notes.pdf"),
        allowing(cwd));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("Hello PDF"), result.output());
    assertTrue(result.output().contains("|"), result.output());
    var ranged = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "notes.pdf").put("startLine", 1).put("limit", 1),
        allowing(cwd));
    assertTrue(ranged.ok(), ranged.output());
    assertTrue(ranged.output().contains("Hello PDF"), ranged.output());
  }

  @Test
  void damagedPdfReturnsClearError() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-pdf-bad");
    Files.writeString(cwd.resolve("broken.pdf"), "%PDF-1.1\nthis is not a pdf");
    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "broken.pdf"),
        allowing(cwd));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("%PDF"), result.output());
  }

  @Test
  void oversizedImageIsRejected() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-png-large");
    byte[] huge = new byte[10_485_761];
    huge[0] = (byte) 0x89;
    Files.write(cwd.resolve("huge.png"), huge);
    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "huge.png"),
        allowing(cwd).withSupportsImages(true));

    assertFalse(result.ok(), result.output());
    assertTrue(result.output().contains("too large"), result.output());
  }

  @Test
  void ignoredAndSecretImagesAreNotRead() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-read-png-denied");
    Files.writeString(cwd.resolve(".agentcodeignore"), "hidden.png\nhidden.pdf\n");
    Files.write(cwd.resolve("hidden.png"), PNG_1X1);
    Files.writeString(cwd.resolve("hidden.pdf"), TEXT_PDF);
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");
    com.agentcode.fs.PathRuleService.defaultFor(cwd).reload(cwd);
    var tools = DefaultTools.create();
    var context = allowing(cwd).withSupportsImages(true);

    var ignoredPng = tools.execute("read_file", MAPPER.createObjectNode().put("path", "hidden.png"), context);
    var ignoredPdf = tools.execute("read_file", MAPPER.createObjectNode().put("path", "hidden.pdf"), context);
    var secret = tools.execute("read_file", MAPPER.createObjectNode().put("path", ".env"), context);

    assertFalse(ignoredPng.ok(), ignoredPng.output());
    assertTrue(ignoredPng.attachments().isEmpty(), ignoredPng.output());
    assertFalse(ignoredPdf.ok(), ignoredPdf.output());
    assertFalse(ignoredPdf.output().contains("Hello PDF"), ignoredPdf.output());
    assertFalse(secret.ok(), secret.output());
    assertFalse(secret.output().contains("fake-not-a-real-secret"), secret.output());
  }

  private static ToolContext allowing(Path cwd) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-read-media", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    return new ToolContext(cwd, permissions);
  }
}
