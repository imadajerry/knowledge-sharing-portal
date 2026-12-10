package com.quickquery.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickquery.portal.config.QuickQueryProperties;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/**
 * Text embeddings for semantic search, using Gemini when an API key is configured and Ollama
 * otherwise. Every method returns {@code null} on failure so callers can fall back to keyword
 * search instead of failing the request.
 */
@Service
public class EmbeddingService {
  private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
  private static final int GEMINI_BATCH = 100;
  private static final int DIMENSIONS = 768;

  private final QuickQueryProperties properties;
  private final RestClient gemini;
  private final RestClient ollama;

  public EmbeddingService(QuickQueryProperties properties) {
    this.properties = properties;
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(10_000);
    factory.setReadTimeout(120_000);
    this.gemini = RestClient.builder().baseUrl("https://generativelanguage.googleapis.com").requestFactory(factory).build();
    this.ollama = RestClient.builder().baseUrl(properties.ollamaUrl()).requestFactory(factory).build();
  }

  private boolean useGemini() {
    return properties.geminiApiKey() != null && !properties.geminiApiKey().isBlank();
  }

  /** Identifies the model producing vectors; vectors from different models are not comparable. */
  public String modelId() {
    if (useGemini()) {
      String m = properties.geminiEmbeddingModel();
      return "gemini:" + (m == null || m.isBlank() ? "gemini-embedding-001" : m);
    }
    String m = properties.ollamaEmbeddingModel();
    return "ollama:" + (m == null || m.isBlank() ? "nomic-embed-text" : m);
  }

  /** Embeds documents for indexing. Returns one vector per input, or null if embedding failed. */
  public List<float[]> embedDocuments(List<String> texts) {
    if (texts.isEmpty()) return List.of();
    try {
      return useGemini() ? geminiBatch(texts, "RETRIEVAL_DOCUMENT") : ollamaBatch(texts, "search_document: ");
    } catch (Exception e) {
      log.warn("Document embedding failed with {}: {}", modelId(), e.getMessage());
      return null;
    }
  }

  /** Embeds a search query. Returns null if embedding failed. */
  public float[] embedQuery(String text) {
    try {
      List<float[]> out = useGemini() ? geminiBatch(List.of(text), "RETRIEVAL_QUERY") : ollamaBatch(List.of(text), "search_query: ");
      return out == null || out.isEmpty() ? null : out.get(0);
    } catch (Exception e) {
      log.warn("Query embedding failed with {}: {}", modelId(), e.getMessage());
      return null;
    }
  }

  private List<float[]> geminiBatch(List<String> texts, String taskType) {
    String model = modelId().substring("gemini:".length());
    List<float[]> out = new ArrayList<>();
    for (int start = 0; start < texts.size(); start += GEMINI_BATCH) {
      List<Map<String, Object>> requests = new ArrayList<>();
      for (String text : texts.subList(start, Math.min(texts.size(), start + GEMINI_BATCH))) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("model", "models/" + model);
        req.put("content", Map.of("parts", List.of(Map.of("text", text))));
        req.put("taskType", taskType);
        req.put("outputDimensionality", DIMENSIONS);
        requests.add(req);
      }
      JsonNode response = gemini.post()
          .uri("/v1beta/models/" + model + ":batchEmbedContents")
          .header("x-goog-api-key", properties.geminiApiKey())
          .contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("requests", requests))
          .retrieve()
          .body(JsonNode.class);
      JsonNode embeddings = response == null ? null : response.path("embeddings");
      if (embeddings == null || !embeddings.isArray() || embeddings.size() != requests.size()) {
        throw new IllegalStateException("unexpected embedding response");
      }
      for (JsonNode e : embeddings) out.add(toVector(e.path("values")));
    }
    return out;
  }

  private List<float[]> ollamaBatch(List<String> texts, String prefix) {
    String model = modelId().substring("ollama:".length());
    // nomic-embed-text expects task prefixes; other models ignore them harmlessly.
    List<String> input = texts.stream().map(t -> prefix + t).toList();
    JsonNode response = ollama.post()
        .uri("/api/embed")
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("model", model, "input", input))
        .retrieve()
        .body(JsonNode.class);
    JsonNode embeddings = response == null ? null : response.path("embeddings");
    if (embeddings == null || !embeddings.isArray() || embeddings.size() != texts.size()) {
      throw new IllegalStateException("unexpected embedding response");
    }
    List<float[]> out = new ArrayList<>();
    for (JsonNode e : embeddings) out.add(toVector(e));
    return out;
  }

  private static float[] toVector(JsonNode values) {
    float[] v = new float[values.size()];
    for (int i = 0; i < v.length; i++) v[i] = (float) values.get(i).asDouble();
    if (v.length == 0) throw new IllegalStateException("empty embedding");
    return v;
  }
}
