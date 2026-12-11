package com.quickquery.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/** Splits course content into retrieval chunks for the subject AI assistant. */
final class TextChunker {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** A chunk of text with a human-readable label (e.g. the unit title). */
  record Piece(String label, String text) {}

  private TextChunker() {}

  /**
   * One chunk per syllabus module (title, summary, topics, objectives, key terms), plus a
   * course overview chunk. Modules are natural retrieval units, so they are not split further.
   */
  static List<Piece> syllabusPieces(String contentJson) {
    List<Piece> pieces = new ArrayList<>();
    JsonNode root;
    try {
      root = MAPPER.readTree(contentJson);
    } catch (Exception e) {
      return pieces;
    }
    if (root == null || !root.isObject()) return pieces;

    String courseTitle = root.path("courseTitle").asText("").trim();
    String overview = root.path("overview").asText("").trim();
    String prereqs = join(root.path("prerequisites"), ", ");
    if (!overview.isEmpty() || !prereqs.isEmpty()) {
      StringBuilder sb = new StringBuilder();
      if (!courseTitle.isEmpty()) sb.append("Course: ").append(courseTitle).append('\n');
      if (!overview.isEmpty()) sb.append("Overview: ").append(overview).append('\n');
      if (!prereqs.isEmpty()) sb.append("Prerequisites: ").append(prereqs).append('\n');
      sb.append("Units: ");
      List<String> titles = new ArrayList<>();
      root.path("modules").forEach(m -> titles.add(m.path("title").asText("")));
      sb.append(String.join("; ", titles));
      pieces.add(new Piece("Course overview", sb.toString().trim()));
    }

    for (JsonNode module : root.path("modules")) {
      String title = module.path("title").asText("").trim();
      StringBuilder sb = new StringBuilder();
      sb.append("Unit: ").append(title).append('\n');
      appendLine(sb, "Summary", module.path("summary").asText(""));
      appendLine(sb, "Topics", join(module.path("topics"), "; "));
      appendLine(sb, "Learning objectives", join(module.path("learningObjectives"), "; "));
      appendLine(sb, "Key terms", join(module.path("keyTerms"), ", "));
      appendLine(sb, "Difficulty", module.path("difficulty").asText(""));
      appendLine(sb, "Resources", join(module.path("suggestedResources"), "; "));
      pieces.add(new Piece(title.isEmpty() ? "Syllabus unit" : title, sb.toString().trim()));
    }
    return pieces;
  }

  /**
   * Splits free text into chunks of about {@code size} characters with {@code overlap}
   * characters repeated between neighbours, cutting at paragraph or sentence ends when possible.
   */
  static List<String> textChunks(String text, int size, int overlap) {
    List<String> chunks = new ArrayList<>();
    if (text == null) return chunks;
    String clean = text.replace("\r\n", "\n").replaceAll("[ \\t]+", " ").replaceAll("\n{3,}", "\n\n").strip();
    if (clean.isEmpty()) return chunks;
    int pos = 0;
    while (pos < clean.length()) {
      int end = Math.min(pos + size, clean.length());
      if (end < clean.length()) {
        int cut = lastBoundary(clean, pos + size / 2, end);
        if (cut > pos) end = cut;
      }
      String chunk = clean.substring(pos, end).strip();
      if (!chunk.isEmpty()) chunks.add(chunk);
      if (end >= clean.length()) break;
      int next = end - overlap;
      // start the overlap at a word boundary so chunks don't begin mid-word
      while (next > pos && next < end && !Character.isWhitespace(clean.charAt(next - 1))) next++;
      pos = Math.max(next, pos + 1);
    }
    return chunks;
  }

  private static int lastBoundary(String s, int from, int to) {
    int para = s.lastIndexOf("\n\n", to);
    if (para >= from) return para + 2;
    for (int i = to - 1; i >= from; i--) {
      char c = s.charAt(i);
      if ((c == '.' || c == '?' || c == '!' || c == '\n') && i + 1 < s.length() && Character.isWhitespace(s.charAt(i + 1))) {
        return i + 1;
      }
    }
    int space = s.lastIndexOf(' ', to);
    return space >= from ? space + 1 : -1;
  }

  private static void appendLine(StringBuilder sb, String label, String value) {
    if (value != null && !value.isBlank()) sb.append(label).append(": ").append(value.trim()).append('\n');
  }

  private static String join(JsonNode array, String sep) {
    List<String> values = new ArrayList<>();
    if (array.isArray()) array.forEach(v -> {
      String s = v.asText("").trim();
      if (!s.isEmpty()) values.add(s);
    });
    return String.join(sep, values);
  }
}
