package com.quickquery.portal.service;

import com.quickquery.portal.config.QuickQueryProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileStorageService {
  private static final Set<String> ALLOWED_TYPES = Set.of(
      "text/plain",
      "application/pdf",
      "image/png",
      "image/jpeg",
      "image/gif",
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
  );

  private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
  /** A text layer shorter than this per page means the PDF is (mostly) scanned images. */
  private static final int MIN_CHARS_PER_PAGE = 40;
  /** Largest word/document.xml we will unpack (guards against zip bombs). */
  private static final int MAX_DOCX_XML_BYTES = 30 * 1024 * 1024;

  private final Path uploadRoot;
  private final OllamaService llm;

  public FileStorageService(QuickQueryProperties properties, OllamaService llm) {
    this.uploadRoot = Path.of(properties.uploadDir()).toAbsolutePath().normalize();
    this.llm = llm;
  }

  public StoredFile store(UUID subjectId, MultipartFile file) {
    if (file == null || file.isEmpty()) {
      throw new IllegalArgumentException("File is required");
    }
    String contentType = file.getContentType() == null ? "application/octet-stream" : file.getContentType();
    if (!ALLOWED_TYPES.contains(contentType)) {
      throw new IllegalArgumentException("Unsupported file type: " + contentType);
    }
    try {
      Path subjectDir = uploadRoot.resolve(subjectId.toString()).normalize();
      Files.createDirectories(subjectDir);
      String safeName = file.getOriginalFilename() == null ? "upload" : file.getOriginalFilename().replaceAll("[^A-Za-z0-9._-]", "_");
      Path target = subjectDir.resolve(UUID.randomUUID() + "-" + safeName).normalize();
      if (!target.startsWith(subjectDir)) {
        throw new IllegalArgumentException("Invalid file name");
      }
      file.transferTo(target);
      return new StoredFile(safeName, contentType, target.toString(), extractText(file, contentType));
    } catch (IOException e) {
      throw new IllegalStateException("Failed to store file", e);
    }
  }

  private String extractText(MultipartFile file, String contentType) throws IOException {
    String name = file.getOriginalFilename();
    if ("text/plain".equals(contentType)) {
      return new String(file.getBytes(), StandardCharsets.UTF_8);
    }
    if ("application/pdf".equals(contentType)) {
      byte[] bytes = file.getBytes();
      String text = "";
      int pages = 1;
      try (var document = Loader.loadPDF(bytes)) {
        pages = Math.max(1, document.getNumberOfPages());
        String extracted = new PDFTextStripper().getText(document);
        text = extracted == null ? "" : extracted;
      } catch (Exception e) {
        return "PDF uploaded: " + name + " (text extraction failed: " + e.getMessage() + ")";
      }
      if (text.strip().length() >= pages * MIN_CHARS_PER_PAGE) {
        return text;
      }
      // Scanned or image-only PDF: read it with the vision model instead.
      String transcribed = llm.transcribeDocument(bytes, contentType);
      if (transcribed != null) return transcribed;
      return text.isBlank()
          ? "PDF uploaded: " + name + " (no extractable text found — it looks scanned. Configure GEMINI_API_KEY to read scanned PDFs.)"
          : text;
    }
    if (contentType.startsWith("image/")) {
      String transcribed = llm.transcribeDocument(file.getBytes(), contentType);
      if (transcribed != null) return transcribed;
      return "Image uploaded: " + name + ". Configure GEMINI_API_KEY (or OLLAMA_VISION_MODEL) to read text from images.";
    }
    if (DOCX.equals(contentType)) {
      try (InputStream is = file.getInputStream()) {
        String text = docxText(is);
        if (!text.isBlank()) return text;
      } catch (Exception e) {
        return "Word document uploaded: " + name + " (text extraction failed: " + e.getMessage() + ")";
      }
    }
    return "File uploaded: " + name;
  }

  /** Plain text of a .docx: paragraphs become lines, tabs and line breaks are kept. */
  static String docxText(InputStream docx) throws IOException {
    try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(docx)) {
      java.util.zip.ZipEntry entry;
      while ((entry = zip.getNextEntry()) != null) {
        if (!"word/document.xml".equals(entry.getName())) continue;
        byte[] xmlBytes = zip.readNBytes(MAX_DOCX_XML_BYTES + 1);
        if (xmlBytes.length > MAX_DOCX_XML_BYTES) throw new IOException("document is too large");
        String xml = new String(xmlBytes, StandardCharsets.UTF_8)
            .replaceAll("</w:p>", "\n")
            .replaceAll("<w:tab/>", "\t")
            .replaceAll("<w:br/>", "\n")
            .replaceAll("<[^>]+>", "");
        return xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&amp;", "&")
            .replaceAll("[ \t]+\n", "\n").replaceAll("\n{3,}", "\n\n").strip();
      }
    }
    return "";
  }

  public record StoredFile(String fileName, String contentType, String storagePath, String extractedText) {}
}
