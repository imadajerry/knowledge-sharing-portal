package com.quickquery.portal.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Evaluation checks that need no AI model, so they run in every build: long syllabi are split
 * without losing or breaking units, and keyword retrieval finds the right unit for typical questions.
 */
class OfflineEvalTest {

  @Test
  void longSyllabusIsSplitAtUnitBoundariesForOllama() {
    String text = EvalSupport.resource("ml-long.txt");
    List<String> parts = SyllabusSplitter.split(text, 8_000);

    assertTrue(parts.size() >= 2, "fixture should need more than one Ollama request");
    assertEquals(text, String.join("", parts), "no syllabus text may be dropped");

    Pattern heading = Pattern.compile("(?m)^UNIT [IVX]+:");
    int headings = 0;
    for (String part : parts) {
      Matcher m = heading.matcher(part);
      while (m.find()) headings++;
    }
    assertEquals(6, headings, "every unit heading must survive splitting intact");
    for (String part : parts.subList(1, parts.size())) {
      assertTrue(part.startsWith("UNIT "), "later parts should start at a unit heading");
    }
  }

  @Test
  void longSyllabusFitsInOneGeminiRequest() {
    assertEquals(1, SyllabusSplitter.split(EvalSupport.resource("ml-long.txt"), 60_000).size());
  }

  @Test
  void keywordRetrievalFindsTheRightUnit() {
    List<String> misses = EvalSupport.newList();
    double hitAt3 = EvalSupport.hitRate(EvalSupport.referenceChunks(), null, null, 3, misses);
    System.out.printf("Keyword retrieval hit@3 = %.2f, misses: %s%n", hitAt3, misses);
    assertTrue(hitAt3 >= 0.8, "keyword hit@3 too low: " + misses);
  }
}
