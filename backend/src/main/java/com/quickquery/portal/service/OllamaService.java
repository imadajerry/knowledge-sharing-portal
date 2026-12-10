package com.quickquery.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quickquery.portal.config.QuickQueryProperties;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class OllamaService {
  private static final Logger log = LoggerFactory.getLogger(OllamaService.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Default Gemini model alias; always points at Google's current Flash model. */
  static final String DEFAULT_GEMINI_MODEL = "gemini-flash-latest";

  /** Max syllabus chars per Gemini request (~15k tokens in, leaves ample room for JSON out). */
  private static final int GEMINI_SYLLABUS_CHUNK_CHARS = 60_000;

  /** Max syllabus chars per Ollama request, sized to fit {@link #OLLAMA_NUM_CTX} with the output. */
  private static final int OLLAMA_SYLLABUS_CHUNK_CHARS = 8_000;

  private static final int GEMINI_MAX_OUTPUT_TOKENS = 32_768;
  private static final int OLLAMA_NUM_CTX = 16_384;
  private static final int OLLAMA_NUM_PREDICT = 8_192;

  /** Maximum chars of Q&A context assembled from approved materials. */
  private static final int QA_CONTEXT_MAX_CHARS = 6_000;

  /** Approximate size of each chunk when splitting approved context (improvement 7). */
  private static final int CHUNK_SIZE = 500;

  /** Number of top-scoring chunks used as Q&A context (improvement 7). */
  private static final int TOP_CHUNKS = 8;

  private final RestClient restClient;
  private final RestClient geminiRestClient;
  private final QuickQueryProperties properties;

  public OllamaService(QuickQueryProperties properties) {
    this.properties = properties;
    // 120 s read timeout — local LLM generation can be slow but shouldn't hang forever
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(10_000);
    factory.setReadTimeout(240_000);  // 4 min — 4096-token output needs more time
    this.restClient = RestClient.builder()
        .baseUrl(properties.ollamaUrl())
        .requestFactory(factory)
        .build();
    this.geminiRestClient = RestClient.builder()
        .baseUrl("https://generativelanguage.googleapis.com")
        .requestFactory(factory)
        .build();
  }

  // -------------------------------------------------------------------------
  // Public API
  // -------------------------------------------------------------------------

  /**
   * Extracts a structured {@code {"modules":[…]}} outline from the syllabus text.
   *
   * <p>The whole syllabus is processed: long documents are split at Unit/Module/Chapter
   * headings into parts that fit the model's context window, each part is extracted
   * separately, and the resulting modules are merged. If any part fails, the result is
   * marked as failed (with the reason) instead of silently returning placeholder content.
   */
  public GeneratedJson generateSyllabusContent(String syllabusText) {
    String text = syllabusText == null ? "" : syllabusText.strip();
    String fallback = fallbackSyllabusJson(text);
    if (text.isBlank()) {
      return GeneratedJson.failed(null, fallback, "No text could be extracted from the syllabus file.");
    }

    int chunkChars = hasGemini() ? GEMINI_SYLLABUS_CHUNK_CHARS : OLLAMA_SYLLABUS_CHUNK_CHARS;
    List<String> parts = SyllabusSplitter.split(text, chunkChars);
    ArrayNode modules = MAPPER.createArrayNode();
    StringBuilder raw = new StringBuilder();
    ObjectNode courseInfo = MAPPER.createObjectNode();
    Set<String> prerequisites = new java.util.LinkedHashSet<>();

    for (int i = 0; i < parts.size(); i++) {
      LlmJson result = generateJson(syllabusPrompt(parts.get(i), i + 1, parts.size()));
      if (result.raw() != null) {
        if (!raw.isEmpty()) raw.append("\n\n");
        raw.append(result.raw());
      }
      if (result.json() == null) {
        String where = parts.size() > 1 ? " (part " + (i + 1) + " of " + parts.size() + ")" : "";
        return GeneratedJson.failed(raw.isEmpty() ? null : raw.toString(), fallback, result.error() + where);
      }
      for (String field : List.of("courseTitle", "overview")) {
        String value = result.json().path(field).asText("").trim();
        if (!value.isEmpty() && !courseInfo.has(field)) courseInfo.put(field, value);
      }
      result.json().path("prerequisites").forEach(p -> {
        String value = p.asText("").trim();
        if (!value.isEmpty()) prerequisites.add(value);
      });
      JsonNode partModules = result.json().path("modules");
      if (partModules.isArray()) partModules.forEach(modules::add);
    }

    ArrayNode merged = SyllabusSplitter.mergeContinuedModules(modules);
    if (merged.isEmpty()) {
      return GeneratedJson.failed(raw.toString(), fallback, "The AI response did not contain any modules.");
    }
    SyllabusSplitter.normaliseWeightage(merged);

    ObjectNode root = MAPPER.createObjectNode();
    root.put("courseTitle", courseInfo.path("courseTitle").asText(""));
    root.put("overview", courseInfo.path("overview").asText(""));
    ArrayNode prereqs = root.putArray("prerequisites");
    prerequisites.forEach(prereqs::add);
    root.set("modules", merged);
    log.info("Syllabus extracted: {} modules from {} chars in {} part(s)", merged.size(), text.length(), parts.size());
    return new GeneratedJson(raw.toString(), root.toString(), null);
  }

  private String syllabusPrompt(String syllabusPart, int partNumber, int totalParts) {
    String partNote = totalParts <= 1 ? "" : """

        NOTE: The syllabus is long, so you are seeing part %d of %d. Extract ONLY the units in this part.
        If this part starts in the middle of a unit (no unit heading before the first topics),
        put those topics in a module whose title is exactly "(continued)".
        """.formatted(partNumber, totalParts);

    return """
        You are a curriculum data extractor. Your ONLY job is to read the syllabus below and
        convert it into JSON. Do NOT summarize, do NOT paraphrase, do NOT invent content.
        Copy topic names and subtopics exactly as they appear in the syllabus.

        Output ONLY valid JSON — no explanation, no markdown, no code fences. Use this schema:
        {
          "courseTitle": "<course name as written, or empty string if not stated>",
          "overview": "<two or three sentences describing what the whole course covers>",
          "prerequisites": ["<prerequisite course or skill stated in the syllabus>"],
          "modules": [
            {
              "title": "<Unit/Module title exactly as written, e.g. Unit I: Introduction to Python>",
              "weightagePercent": <hours or marks weight as a number, 0 if not stated>,
              "topics": [
                "<subtopic exactly as written>",
                "<subtopic exactly as written>"
              ],
              "learningObjectives": ["<objective verbatim from syllabus>"],
              "summary": "<two sentences describing what this unit covers and why it matters>",
              "keyTerms": ["<important technical term from this unit>"],
              "difficulty": "<Introductory | Intermediate | Advanced>",
              "estimatedHours": <lecture hours if stated, otherwise 0>,
              "suggestedResources": ["<textbook or reference listed in syllabus>"]
            }
          ]
        }

        CRITICAL RULES:
        - One module object per Unit/Module/Chapter found in the syllabus.
        - The topics array MUST list every subtopic and sub-subtopic from that unit. Do not merge or skip any.
        - Copy topic names verbatim — do not rephrase.
        - If the syllabus has 5 units, the modules array must have exactly 5 objects.
        - suggestedResources should list actual book/reference names from the syllabus if present.
        - summary, overview, keyTerms and difficulty are the only fields you may write in your own words;
          keyTerms should be 3 to 8 terms taken from the unit's topics.
        - weightagePercent should reflect stated hours or marks; use 0 when nothing is stated.
        - Do NOT output anything outside the JSON object.
        """ + partNote + "\nSyllabus text:\n" + syllabusPart;
  }

  /**
   * Improvement 7: Answer a student question using chunked, relevance-ranked approved context
   * instead of passing the full raw JSON blob.
   */
  public String answerStudentQuestion(String question, String subjectTitle, String approvedContextRaw) {
    // If there's no approved content at all, don't let the LLM hallucinate a random course
    if (approvedContextRaw == null || approvedContextRaw.isBlank()) {
      return "No approved course materials are available yet for this subject. " +
          "Please ask your teacher to upload and approve the syllabus content before using the AI assistant.";
    }

    String relevantContext = buildRelevantContext(question, approvedContextRaw);

    String prompt = """
        You are a helpful teaching assistant for the course "%s".
        Answer the student's question using ONLY the course context provided below.
        Do NOT use your general knowledge — if the context does not cover the topic,
        say "This topic is not covered in the approved course materials" instead of guessing.

        Course context:
        """ .formatted(subjectTitle != null ? subjectTitle : "Unknown Course")
        + "\n" + relevantContext + "\n\nStudent question:\n" + question;

    return generateText(prompt, "I could not reach the local LLM. Please ask your teacher to clarify this question.");
  }

  public boolean hasGemini() {
    return properties.geminiApiKey() != null && !properties.geminiApiKey().isBlank();
  }

  /** Quick health check — checks Gemini API key presence or pings Ollama's /api/tags endpoint. */
  public boolean isAvailable() {
    if (hasGemini()) {
      return true;
    }
    try {
      restClient.get().uri("/api/tags").retrieve().body(JsonNode.class);
      return true;
    } catch (Exception e) {
      log.warn("Ollama health check failed: {}", e.getMessage());
      return false;
    }
  }

  // -------------------------------------------------------------------------
  // Improvement 7: context chunking & relevance ranking
  // -------------------------------------------------------------------------

  /**
   * Splits the raw approved-content JSON blobs into ~500-char text chunks,
   * scores each chunk against the question's keywords, and returns the top-N
   * chunks concatenated (up to {@link #QA_CONTEXT_MAX_CHARS} chars).
   */
  private String buildRelevantContext(String question, String rawJson) {
    if (rawJson == null || rawJson.isBlank()) return "";

    Set<String> keywords = extractKeywords(question);
    List<String> chunks = new ArrayList<>();

    // rawJson may be multiple JSON blobs concatenated with newlines
    for (String blob : rawJson.split("\\n\\n+")) {
      chunks.addAll(splitToChunks(flattenJsonToText(blob)));
    }

    if (chunks.isEmpty()) return abbreviate(rawJson, QA_CONTEXT_MAX_CHARS);

    // Score each chunk by keyword overlap (simple TF-style)
    record Scored(String text, long score) {}
    List<Scored> scored = chunks.stream()
        .map(chunk -> {
          String lower = chunk.toLowerCase();
          long hits = keywords.stream().filter(lower::contains).count();
          return new Scored(chunk, hits);
        })
        .sorted((a, b) -> Long.compare(b.score(), a.score()))
        .toList();

    StringBuilder context = new StringBuilder();
    for (int i = 0; i < Math.min(TOP_CHUNKS, scored.size()); i++) {
      String chunk = scored.get(i).text();
      if (context.length() + chunk.length() > QA_CONTEXT_MAX_CHARS) break;
      context.append(chunk).append("\n\n");
    }
    return context.toString().trim();
  }

  /** Very lightweight keyword extractor — splits on whitespace and removes stop words. */
  private Set<String> extractKeywords(String question) {
    Set<String> stopWords = Set.of(
        "a", "an", "the", "is", "are", "was", "were", "be", "been", "being",
        "have", "has", "had", "do", "does", "did", "will", "would", "could", "should",
        "what", "how", "why", "when", "where", "who", "which", "that", "this",
        "i", "me", "my", "you", "your", "we", "our", "in", "on", "at", "to", "of",
        "and", "or", "but", "not", "for", "with", "can", "please", "explain"
    );
    return Arrays.stream(question.toLowerCase().split("[^a-z0-9]+"))
        .filter(w -> w.length() > 2 && !stopWords.contains(w))
        .collect(Collectors.toSet());
  }

  /** Flatten a JSON blob to a plain-text string that is useful for context. */
  private String flattenJsonToText(String jsonBlob) {
    try {
      JsonNode root = MAPPER.readTree(jsonBlob);
      StringBuilder sb = new StringBuilder();
      flattenNode(root, sb);
      return sb.toString().trim();
    } catch (Exception e) {
      return jsonBlob;
    }
  }

  private void flattenNode(JsonNode node, StringBuilder sb) {
    if (node.isTextual()) {
      sb.append(node.asText()).append(' ');
    } else if (node.isArray()) {
      node.forEach(child -> flattenNode(child, sb));
    } else if (node.isObject()) {
      node.fields().forEachRemaining(entry -> {
        sb.append(entry.getKey()).append(": ");
        flattenNode(entry.getValue(), sb);
        sb.append('\n');
      });
    } else if (!node.isNull()) {
      sb.append(node.asText()).append(' ');
    }
  }

  /** Split a long text into chunks of roughly {@link #CHUNK_SIZE} chars at sentence boundaries. */
  private List<String> splitToChunks(String text) {
    List<String> chunks = new ArrayList<>();
    if (text == null || text.isBlank()) return chunks;
    String[] sentences = text.split("(?<=[.!?\\n])\\s+");
    StringBuilder current = new StringBuilder();
    for (String sentence : sentences) {
      if (current.length() + sentence.length() > CHUNK_SIZE && !current.isEmpty()) {
        chunks.add(current.toString().trim());
        current = new StringBuilder();
      }
      current.append(sentence).append(' ');
    }
    if (!current.isEmpty()) chunks.add(current.toString().trim());
    return chunks;
  }

  // -------------------------------------------------------------------------
  // Core LLM methods (Gemini + Ollama hybrid)
  // -------------------------------------------------------------------------

  /** Result of a JSON generation call: parsed JSON on success, otherwise an error reason. */
  record LlmJson(String raw, JsonNode json, String error) {
    static LlmJson ok(String raw, JsonNode json) { return new LlmJson(raw, json, null); }
    static LlmJson fail(String raw, String error) { return new LlmJson(raw, null, error); }
  }

  /** Generates structured JSON using Gemini (if configured, falling back to Ollama) or Ollama. */
  private LlmJson generateJson(String prompt) {
    if (hasGemini()) {
      LlmJson gemini = generateGeminiJson(prompt);
      if (gemini.json() != null) return gemini;
      log.warn("Gemini JSON generation failed: {}. Trying Ollama.", gemini.error());
      LlmJson ollama = generateOllamaJson(prompt);
      if (ollama.json() != null) return ollama;
      return LlmJson.fail(gemini.raw() != null ? gemini.raw() : ollama.raw(),
          "Gemini: " + gemini.error() + " | Ollama: " + ollama.error());
    }
    return generateOllamaJson(prompt);
  }

  private String generateText(String prompt, String fallback) {
    if (hasGemini()) {
      return generateGeminiText(prompt, fallback);
    }
    return generateOllamaText(prompt, fallback);
  }

  private String geminiModel() {
    return properties.geminiModel() != null && !properties.geminiModel().isBlank()
        ? properties.geminiModel()
        : DEFAULT_GEMINI_MODEL;
  }

  /** Calls Gemini generateContent and returns the parsed response envelope. */
  private JsonNode callGemini(String prompt, Map<String, Object> generationConfig) throws Exception {
    Map<String, Object> request = Map.of(
        "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
        "generationConfig", generationConfig
    );
    String responseBody = geminiRestClient.post()
        .uri("/v1beta/models/" + geminiModel() + ":generateContent")
        .header("x-goog-api-key", properties.geminiApiKey())
        .contentType(MediaType.APPLICATION_JSON)
        .body(request)
        .retrieve()
        .body(String.class);
    if (responseBody == null || responseBody.isBlank()) return MAPPER.createObjectNode();
    return MAPPER.readTree(responseBody);
  }

  /** Concatenates all text parts of the first candidate (Gemini can split output across parts). */
  private static String geminiText(JsonNode candidate) {
    StringBuilder sb = new StringBuilder();
    for (JsonNode part : candidate.path("content").path("parts")) {
      if (part.path("thought").asBoolean(false)) continue;
      sb.append(part.path("text").asText(""));
    }
    return sb.toString();
  }

  private LlmJson generateGeminiJson(String prompt) {
    try {
      Map<String, Object> generationConfig = Map.of(
          "temperature", 0.1,
          "maxOutputTokens", GEMINI_MAX_OUTPUT_TOKENS,
          "responseMimeType", "application/json"
      );
      JsonNode response = callGemini(prompt, generationConfig);
      JsonNode candidates = response.path("candidates");
      if (!candidates.isArray() || candidates.isEmpty()) {
        String blocked = response.path("promptFeedback").path("blockReason").asText("");
        return LlmJson.fail(null, blocked.isBlank() ? "Gemini returned no candidates" : "Gemini blocked the prompt: " + blocked);
      }
      JsonNode candidate = candidates.get(0);
      String raw = geminiText(candidate);
      String finishReason = candidate.path("finishReason").asText("");
      if ("MAX_TOKENS".equals(finishReason)) {
        return LlmJson.fail(raw, "Gemini output hit the token limit before finishing");
      }
      if (raw.isBlank()) {
        return LlmJson.fail(null, "Gemini returned an empty response (finishReason=" + finishReason + ")");
      }
      JsonNode json = parseLlmJson(raw);
      if (json == null) return LlmJson.fail(raw, "Gemini output was not valid JSON");
      log.info("Extracted JSON via Gemini model {}", geminiModel());
      return LlmJson.ok(raw, json);
    } catch (Exception e) {
      return LlmJson.fail(null, "Gemini request failed (model " + geminiModel() + "): " + abbreviate(e.getMessage(), 300));
    }
  }

  private String generateGeminiText(String prompt, String fallback) {
    try {
      JsonNode response = callGemini(prompt, Map.of("temperature", 0.3, "maxOutputTokens", 8192));
      JsonNode candidates = response.path("candidates");
      if (!candidates.isArray() || candidates.isEmpty()) {
        return generateOllamaText(prompt, fallback);
      }
      String text = geminiText(candidates.get(0));
      return text.isBlank() ? generateOllamaText(prompt, fallback) : text;
    } catch (Exception e) {
      log.warn("Gemini text generation failed (falling back to Ollama or default): {}", e.getMessage());
      return generateOllamaText(prompt, fallback);
    }
  }

  private LlmJson generateOllamaJson(String prompt) {
    try {
      Map<String, Object> options = new LinkedHashMap<>();
      options.put("num_ctx", OLLAMA_NUM_CTX);
      options.put("num_predict", OLLAMA_NUM_PREDICT);
      options.put("temperature", 0.1);

      Map<String, Object> request = new LinkedHashMap<>();
      request.put("model", properties.ollamaModel());
      request.put("prompt", prompt);
      request.put("stream", false);
      request.put("format", "json");
      request.put("options", options);

      String responseBody = restClient.post()
          .uri("/api/generate")
          .contentType(MediaType.APPLICATION_JSON)
          .body(request)
          .retrieve()
          .body(String.class);

      if (responseBody == null || responseBody.isBlank()) {
        return LlmJson.fail(null, "Ollama returned an empty response");
      }
      JsonNode responseNode = MAPPER.readTree(responseBody);
      if (responseNode.has("error")) {
        return LlmJson.fail(null, "Ollama error: " + responseNode.path("error").asText());
      }
      String raw = responseNode.path("response").asText("");
      if ("length".equals(responseNode.path("done_reason").asText(""))) {
        return LlmJson.fail(raw, "Ollama output hit the token limit before finishing");
      }
      if (raw.isBlank()) return LlmJson.fail(null, "Ollama returned an empty response");
      JsonNode json = parseLlmJson(raw);
      if (json == null) return LlmJson.fail(raw, "Ollama output was not valid JSON");
      return LlmJson.ok(raw, json);
    } catch (Exception e) {
      return LlmJson.fail(null, "Ollama request failed: " + abbreviate(e.getMessage(), 300));
    }
  }

  /** Parses model output as JSON, tolerating markdown code fences or text around the object. */
  static JsonNode parseLlmJson(String raw) {
    if (raw == null) return null;
    String s = raw.strip();
    if (s.startsWith("```")) {
      s = s.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```\\s*$", "");
    }
    try {
      JsonNode node = MAPPER.readTree(s);
      if (node != null && node.isObject()) return node;
    } catch (Exception ignored) {
      // try extracting the outermost object below
    }
    int start = s.indexOf('{');
    int end = s.lastIndexOf('}');
    if (start < 0 || end <= start) return null;
    try {
      JsonNode node = MAPPER.readTree(s.substring(start, end + 1));
      return node != null && node.isObject() ? node : null;
    } catch (Exception e) {
      return null;
    }
  }

  private String generateOllamaText(String prompt, String fallback) {
    try {
      Map<String, Object> options = new LinkedHashMap<>();
      options.put("num_ctx", OLLAMA_NUM_CTX);

      Map<String, Object> request = new LinkedHashMap<>();
      request.put("model", properties.ollamaModel());
      request.put("prompt", prompt);
      request.put("stream", false);
      request.put("options", options);

      JsonNode response = restClient.post()
          .uri("/api/generate")
          .contentType(MediaType.APPLICATION_JSON)
          .body(request)
          .retrieve()
          .body(JsonNode.class);

      String generated = response == null ? null : response.path("response").asText(null);
      return generated == null || generated.isBlank() ? fallback : generated;

    } catch (Exception e) {
      log.warn("Ollama text generation failed (using fallback): {}", e.getMessage());
      return fallback;
    }
  }

  // -------------------------------------------------------------------------
  // Helpers
  // -------------------------------------------------------------------------

  /** Improvement 5: clean fallback that matches the flattened modules-only schema. */
  private String fallbackSyllabusJson(String syllabusText) {
    String summary = abbreviate(
        syllabusText == null || syllabusText.isBlank() ? "Uploaded syllabus" : syllabusText, 700);
    return """
        {
          "modules": [
            {
              "title": "Uploaded Syllabus — Pending Review",
              "weightagePercent": 100,
              "topics": ["Initial syllabus analysis"],
              "learningObjectives": ["Review uploaded syllabus", "Identify key learning needs"],
              "summary": %s,
              "suggestedResources": ["Teacher review required before publishing generated material"]
            }
          ]
        }
        """.formatted(quote(summary));
  }

  private String quote(String value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (Exception e) {
      return "\"\"";
    }
  }

  private String abbreviate(String value, int max) {
    if (value == null) return "";
    return value.length() <= max ? value : value.substring(0, max);
  }

  // -------------------------------------------------------------------------
  // Record types
  // -------------------------------------------------------------------------

  /**
   * Improvement 6: wraps the raw LLM string alongside the normalised JSON so that
   * {@link ContentGenerationService} can persist both independently.
   *
   * @param rawLlmResponse the unmodified string returned by Ollama (may be null on error/fallback)
   * @param contentJson    the validated JSON to store as {@code content_json}
   */
  /**
   * Raw model output plus normalised JSON. {@code errorMessage} is non-null when generation
   * failed and {@code contentJson} holds placeholder content instead.
   */
  public record GeneratedJson(String rawLlmResponse, String contentJson, String errorMessage) {
    static GeneratedJson failed(String raw, String fallbackJson, String reason) {
      return new GeneratedJson(raw, fallbackJson, reason);
    }

    public boolean isFailed() {
      return errorMessage != null;
    }
  }
}
