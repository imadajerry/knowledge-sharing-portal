package com.quickquery.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Helpers for processing long syllabi in parts: splitting the text at unit headings so each
 * part fits the model's context, and merging/normalising the modules extracted from each part.
 */
final class SyllabusSplitter {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Matches lines that start a new unit, e.g. "Unit 3", "UNIT-IV", "Module 2:", "Chapter 10". */
  private static final Pattern UNIT_HEADING = Pattern.compile(
      "(?im)^[ \\t]*(?:unit|module|chapter|part|block)[ \\t]*[-–:.]?[ \\t]*(?:[0-9]+|[ivxlc]+)\\b");

  /** Title the model is told to use for topics that continue a unit from the previous part. */
  static final String CONTINUED_TITLE = "(continued)";

  private SyllabusSplitter() {}

  /**
   * Splits {@code text} into parts of at most {@code maxChars}, preferring to cut at unit
   * headings, then at blank lines, then at line breaks. Returns a single part when it fits.
   */
  static List<String> split(String text, int maxChars) {
    List<String> parts = new ArrayList<>();
    if (text == null || text.isBlank()) return parts;
    if (text.length() <= maxChars) {
      parts.add(text);
      return parts;
    }

    // Cut into sections at unit headings (the preamble before the first heading is its own section).
    List<String> sections = new ArrayList<>();
    Matcher m = UNIT_HEADING.matcher(text);
    int last = 0;
    while (m.find()) {
      if (m.start() > last) sections.add(text.substring(last, m.start()));
      last = m.start();
    }
    sections.add(text.substring(last));

    // Greedily pack sections into parts; split any oversized section further.
    StringBuilder current = new StringBuilder();
    for (String section : sections) {
      for (String piece : splitOversized(section, maxChars)) {
        if (current.length() + piece.length() > maxChars && !current.isEmpty()) {
          parts.add(current.toString());
          current = new StringBuilder();
        }
        current.append(piece);
      }
    }
    if (!current.isEmpty()) parts.add(current.toString());
    parts.removeIf(String::isBlank);
    return parts;
  }

  private static List<String> splitOversized(String section, int maxChars) {
    List<String> pieces = new ArrayList<>();
    if (section.length() <= maxChars) {
      pieces.add(section);
      return pieces;
    }
    int pos = 0;
    while (pos < section.length()) {
      int end = Math.min(pos + maxChars, section.length());
      if (end < section.length()) {
        int cut = section.lastIndexOf("\n\n", end);
        if (cut <= pos) cut = section.lastIndexOf('\n', end);
        if (cut > pos) end = cut + 1;
      }
      pieces.add(section.substring(pos, end));
      pos = end;
    }
    return pieces;
  }

  /**
   * Merges modules titled {@value #CONTINUED_TITLE} (or repeating the previous title) into the
   * module before them, so a unit split across two parts appears once.
   */
  static ArrayNode mergeContinuedModules(ArrayNode modules) {
    ArrayNode merged = MAPPER.createArrayNode();
    for (JsonNode node : modules) {
      if (!node.isObject()) continue;
      ObjectNode module = (ObjectNode) node;
      String title = module.path("title").asText("").trim();
      ObjectNode previous = merged.isEmpty() ? null : (ObjectNode) merged.get(merged.size() - 1);
      boolean continues = previous != null
          && (title.equalsIgnoreCase(CONTINUED_TITLE)
              || title.equalsIgnoreCase(previous.path("title").asText("").trim()));
      if (continues) {
        for (String field : List.of("topics", "learningObjectives", "keyTerms", "suggestedResources")) {
          appendUnique(previous, field, module.path(field));
        }
        double weight = previous.path("weightagePercent").asDouble(0) + module.path("weightagePercent").asDouble(0);
        previous.put("weightagePercent", weight);
        double hours = previous.path("estimatedHours").asDouble(0) + module.path("estimatedHours").asDouble(0);
        if (hours > 0) previous.put("estimatedHours", hours);
      } else if (title.equalsIgnoreCase(CONTINUED_TITLE)) {
        module.put("title", "Introduction");
        merged.add(module);
      } else {
        merged.add(module);
      }
    }
    return merged;
  }

  private static void appendUnique(ObjectNode target, String field, JsonNode extra) {
    if (!extra.isArray()) return;
    Set<String> values = new LinkedHashSet<>();
    target.path(field).forEach(v -> values.add(v.asText()));
    extra.forEach(v -> values.add(v.asText()));
    ArrayNode out = target.putArray(field);
    values.forEach(out::add);
  }

  /**
   * Rescales {@code weightagePercent} so the modules sum to 100 when the syllabus stated
   * hours or marks (raw numbers), rounding to whole percents. Leaves all-zero weights alone.
   */
  static void normaliseWeightage(ArrayNode modules) {
    double total = 0;
    for (JsonNode m : modules) total += Math.max(0, m.path("weightagePercent").asDouble(0));
    if (total <= 0) return;
    for (JsonNode m : modules) {
      double w = Math.max(0, m.path("weightagePercent").asDouble(0));
      ((ObjectNode) m).put("weightagePercent", Math.round(w * 100.0 / total));
    }
  }
}
