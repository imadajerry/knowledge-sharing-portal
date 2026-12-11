package com.quickquery.portal.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickquery.portal.config.QuickQueryProperties;
import com.quickquery.portal.data.ChunkRepository.Chunk;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Quality evaluation against a real model. Skipped by default; run it with
 * {@code SYMPOSIUM_LIVE_EVAL=1 GEMINI_API_KEY=... mvn test -Dtest=LiveModelEvalTest}
 * (or with OLLAMA_URL / OLLAMA_MODEL for a local model). It prints a small report and fails if
 * extraction drops units or topics, or semantic retrieval misses the right unit.
 */
@EnabledIfEnvironmentVariable(named = "SYMPOSIUM_LIVE_EVAL", matches = "1")
class LiveModelEvalTest {

  private static QuickQueryProperties properties() {
    Map<String, String> env = System.getenv();
    return new QuickQueryProperties(
        "eval-secret-eval-secret-eval-secret-0000", 3600, "target/eval-uploads",
        env.getOrDefault("GEMINI_API_KEY", ""),
        env.getOrDefault("GEMINI_MODEL", OllamaService.DEFAULT_GEMINI_MODEL),
        env.getOrDefault("OLLAMA_URL", "http://localhost:11434"),
        env.getOrDefault("OLLAMA_MODEL", "llama3.1"),
        env.getOrDefault("GEMINI_EMBEDDING_MODEL", "gemini-embedding-001"),
        env.getOrDefault("OLLAMA_EMBEDDING_MODEL", "nomic-embed-text"),
        "",
        "development", "", false, 0, 0);
  }

  @Test
  void syllabusExtractionKeepsEveryUnitAndTopic() {
    OllamaService llm = new OllamaService(properties());
    JsonNode expected = EvalSupport.json("expected.json");
    StringBuilder report = new StringBuilder("\nSyllabus extraction eval\n");
    boolean ok = true;

    for (var entry : (Iterable<Map.Entry<String, JsonNode>>) expected::fields) {
      String file = entry.getKey();
      JsonNode exp = entry.getValue();
      OllamaService.GeneratedJson result = llm.generateSyllabusContent(EvalSupport.resource(file));
      assertFalse(result.isFailed(), file + " failed: " + result.errorMessage());

      int moduleCount = parse(result.contentJson()).path("modules").size();
      double topicRecall = EvalSupport.recall(exp.path("topics"), result.contentJson());
      double resourceRecall = EvalSupport.recall(exp.path("resources"), result.contentJson());
      report.append(String.format("  %-14s modules %d/%d  topic recall %.0f%%  resource recall %.0f%%%n",
          file, moduleCount, exp.path("modules").asInt(), topicRecall * 100, resourceRecall * 100));
      ok &= moduleCount == exp.path("modules").asInt() && topicRecall >= 0.9;
    }
    System.out.println(report);
    assertTrue(ok, "extraction quality below target:" + report);
  }

  @Test
  void semanticRetrievalFindsTheRightUnit() {
    EmbeddingService embeddings = new EmbeddingService(properties());
    List<Chunk> base = EvalSupport.referenceChunks();
    List<float[]> vectors = embeddings.embedDocuments(base.stream().map(Chunk::content).toList());
    assertNotNull(vectors, "embedding model unavailable");
    String model = embeddings.modelId();
    List<Chunk> chunks = new java.util.ArrayList<>();
    for (int i = 0; i < base.size(); i++) {
      Chunk c = base.get(i);
      chunks.add(new Chunk(c.sourceType(), c.sourceId(), c.sourceTitle(), c.chunkIndex(), c.content(), vectors.get(i), model));
    }
    List<String> misses = EvalSupport.newList();
    double hitAt1 = EvalSupport.hitRate(chunks, embeddings::embedQuery, model, 1, misses);
    System.out.printf("%nSemantic retrieval (%s) hit@1 = %.2f, misses: %s%n", model, hitAt1, misses);
    assertTrue(hitAt1 >= 0.8, "semantic hit@1 too low: " + misses);
  }

  private static JsonNode parse(String json) {
    try {
      return EvalSupport.MAPPER.readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void expectedFixtureIsConsistent() {
    assertEquals(6, EvalSupport.json("ml-long.reference.json").path("modules").size());
  }
}
