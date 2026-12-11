package com.quickquery.portal.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class SyllabusSplitterTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void shortSyllabusIsOnePart() {
    assertEquals(List.of("Unit 1: Intro"), SyllabusSplitter.split("Unit 1: Intro", 1000));
  }

  @Test
  void longSyllabusSplitsAtUnitHeadingsWithoutLosingText() {
    StringBuilder sb = new StringBuilder("Course: Machine Learning\n");
    for (int i = 1; i <= 6; i++) {
      sb.append("UNIT ").append(i).append(": Topic ").append(i).append('\n');
      sb.append("detail line ".repeat(40)).append("\n\n");
    }
    String text = sb.toString();

    List<String> parts = SyllabusSplitter.split(text, 1200);

    assertTrue(parts.size() > 1);
    assertEquals(text, String.join("", parts), "no text may be dropped");
    for (String part : parts) {
      assertTrue(part.length() <= 1200);
    }
    // every part after the first should start at a unit heading
    for (String part : parts.subList(1, parts.size())) {
      assertTrue(part.startsWith("UNIT "), part.substring(0, 20));
    }
  }

  @Test
  void oversizedUnitIsSplitAtLineBreaks() {
    String text = "Unit I\n" + "x".repeat(50).concat("\n").repeat(100);
    List<String> parts = SyllabusSplitter.split(text, 500);
    assertEquals(text, String.join("", parts));
    parts.forEach(p -> assertTrue(p.length() <= 500));
  }

  @Test
  void continuedModulesAreMerged() throws Exception {
    ArrayNode modules = (ArrayNode) MAPPER.readTree("""
        [
          {"title":"Unit 1","weightagePercent":10,"topics":["a","b"]},
          {"title":"(continued)","weightagePercent":5,"topics":["b","c"]},
          {"title":"Unit 2","weightagePercent":15,"topics":["d"]}
        ]""");

    ArrayNode merged = SyllabusSplitter.mergeContinuedModules(modules);

    assertEquals(2, merged.size());
    assertEquals("[\"a\",\"b\",\"c\"]", merged.get(0).path("topics").toString());
    assertEquals(15, merged.get(0).path("weightagePercent").asInt());
  }

  @Test
  void weightageIsNormalisedToHundred() throws Exception {
    ArrayNode modules = (ArrayNode) MAPPER.readTree("""
        [{"weightagePercent":12},{"weightagePercent":12},{"weightagePercent":6}]""");
    SyllabusSplitter.normaliseWeightage(modules);
    assertEquals(40, modules.get(0).path("weightagePercent").asInt());
    assertEquals(20, modules.get(2).path("weightagePercent").asInt());
  }

  @Test
  void parsesJsonWrappedInCodeFences() {
    assertNotNull(OllamaService.parseLlmJson("```json\n{\"modules\":[]}\n```"));
    assertNotNull(OllamaService.parseLlmJson("Here you go: {\"modules\":[]} hope it helps"));
    assertNull(OllamaService.parseLlmJson("{\"modules\":[ truncated"));
  }
}
