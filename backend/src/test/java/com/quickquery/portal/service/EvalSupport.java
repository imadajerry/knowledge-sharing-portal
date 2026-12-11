package com.quickquery.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickquery.portal.data.ChunkRepository.Chunk;
import com.quickquery.portal.data.ChunkRepository.Source;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Shared helpers for the syllabus and retrieval evaluation tests (fixtures in test/resources/eval). */
final class EvalSupport {
  static final ObjectMapper MAPPER = new ObjectMapper();

  private EvalSupport() {}

  static String resource(String name) {
    try (InputStream in = EvalSupport.class.getResourceAsStream("/eval/" + name)) {
      if (in == null) throw new IllegalArgumentException("missing eval fixture " + name);
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static JsonNode json(String name) {
    try {
      return MAPPER.readTree(resource(name));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Fraction of expected strings found (case-insensitive substring) anywhere in the generated JSON. */
  static double recall(JsonNode expected, String generatedJson) {
    String haystack = generatedJson.toLowerCase(Locale.ROOT);
    int found = 0;
    for (JsonNode e : expected) {
      if (haystack.contains(e.asText().toLowerCase(Locale.ROOT))) found++;
    }
    return expected.isEmpty() ? 1.0 : (double) found / expected.size();
  }

  static List<Chunk> referenceChunks() {
    String reference = resource("ml-long.reference.json");
    return RetrievalService.buildChunks(List.of(new Source("syllabus", UUID.randomUUID(), "CS601", reference)));
  }

  /** Hit rate at k: share of questions whose expected unit is among the top-k retrieved chunks. */
  static double hitRate(List<Chunk> chunks, java.util.function.Function<String, float[]> embedQuery, String model, int k,
      List<String> misses) {
    JsonNode questions = json("rag-questions.json");
    int hits = 0;
    for (JsonNode q : questions) {
      String question = q.path("question").asText();
      String expected = q.path("expectedTitle").asText();
      List<RetrievalService.Retrieved> top =
          RetrievalService.rank(question, embedQuery == null ? null : embedQuery.apply(question), model, chunks, k);
      boolean hit = top.stream().anyMatch(r -> r.sourceTitle().startsWith(expected));
      if (hit) hits++;
      else misses.add(question + " -> " + top.stream().map(RetrievalService.Retrieved::sourceTitle).toList());
    }
    return (double) hits / questions.size();
  }

  static List<String> newList() {
    return new ArrayList<>();
  }
}
