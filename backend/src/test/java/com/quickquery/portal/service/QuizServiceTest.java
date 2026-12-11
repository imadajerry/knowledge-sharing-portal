package com.quickquery.portal.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class QuizServiceTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void sanitizeKeepsOnlyWellFormedQuestions() {
    String json = """
        {"questions": [
          {"question": "What is velocity?", "options": ["Speed with direction", "Mass", "Force", "Energy"], "answerIndex": 0, "explanation": "Vector."},
          {"question": "Only three options", "options": ["a", "b", "c"], "answerIndex": 0},
          {"question": "Bad answer index", "options": ["a", "b", "c", "d"], "answerIndex": 4},
          {"question": "Duplicate options", "options": ["a", "A", "c", "d"], "answerIndex": 1},
          {"question": "", "options": ["a", "b", "c", "d"], "answerIndex": 1},
          {"question": "what is velocity?", "options": ["w", "x", "y", "z"], "answerIndex": 2},
          {"question": "Newton's second law?", "options": ["F = ma", "E = mc^2", "V = IR", "PV = nRT"], "answerIndex": 0}
        ]}
        """;
    List<QuizService.QuizQuestion> out = QuizService.sanitize(MAPPER.readTree(json), 10);
    assertEquals(2, out.size());
    assertEquals("What is velocity?", out.get(0).question());
    assertEquals("Newton's second law?", out.get(1).question());
    assertEquals(1, QuizService.sanitize(MAPPER.readTree(json), 1).size(), "respects the max");
  }

  @Test
  void scoreMapsOntoUnderstandingLevels() {
    assertEquals("mastered", QuizService.levelFor(5, 5));
    assertEquals("confident", QuizService.levelFor(4, 5));
    assertEquals("okay", QuizService.levelFor(3, 5));
    assertEquals("basic", QuizService.levelFor(2, 5));
    assertEquals("lost", QuizService.levelFor(1, 5));
    assertEquals("lost", QuizService.levelFor(0, 0));
  }
}
