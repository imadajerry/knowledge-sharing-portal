package com.quickquery.portal.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class DocxTextTest {

  @Test
  void extractsParagraphsTabsAndEntities() throws Exception {
    String xml = "<?xml version=\"1.0\"?><w:document><w:body>"
        + "<w:p><w:r><w:t>UNIT I: Kinematics</w:t></w:r></w:p>"
        + "<w:p><w:r><w:t>Velocity</w:t></w:r><w:r><w:tab/><w:t xml:space=\"preserve\">&amp; acceleration &lt;2 weeks&gt;</w:t></w:r></w:p>"
        + "</w:body></w:document>";
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
      zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
      zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
      zip.putNextEntry(new ZipEntry("word/document.xml"));
      zip.write(xml.getBytes(StandardCharsets.UTF_8));
    }
    String text = FileStorageService.docxText(new ByteArrayInputStream(bytes.toByteArray()));
    assertEquals("UNIT I: Kinematics\nVelocity\t& acceleration <2 weeks>", text);
  }
}
