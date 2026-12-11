package com.quickquery.portal.service;

import com.quickquery.portal.data.ChunkRepository;
import com.quickquery.portal.data.ChunkRepository.Chunk;
import com.quickquery.portal.data.ChunkRepository.Source;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Retrieval-augmented generation for the subject AI assistant: indexes approved syllabus
 * content and teacher materials into chunks with embeddings, and finds the chunks most
 * relevant to a question using hybrid semantic (cosine) and keyword (BM25) scoring.
 */
@Service
public class RetrievalService {
  private static final Logger log = LoggerFactory.getLogger(RetrievalService.class);

  static final int CHUNK_SIZE = 1_200;
  static final int CHUNK_OVERLAP = 150;
  static final int TOP_K = 6;
  /** Weight of semantic similarity in the hybrid score (the rest is keyword relevance). */
  static final double SEMANTIC_WEIGHT = 0.7;
  /** Minimum extracted-text length for a material to be worth indexing (skips "PDF uploaded:" stubs). */
  private static final int MIN_MATERIAL_CHARS = 200;

  /** A retrieved chunk and its relevance score. */
  public record Retrieved(String sourceType, String sourceTitle, String content, double score) {}

  private final ChunkRepository chunks;
  private final EmbeddingService embeddings;
  private final ConcurrentHashMap<UUID, Object> locks = new ConcurrentHashMap<>();

  public RetrievalService(ChunkRepository chunks, EmbeddingService embeddings) {
    this.chunks = chunks;
    this.embeddings = embeddings;
  }

  @Async
  public void reindexSubjectAsync(UUID subjectId) {
    try {
      reindexSubject(subjectId);
    } catch (Exception e) {
      log.warn("Reindexing subject {} failed: {}", subjectId, e.getMessage());
    }
  }

  /** Rebuilds the subject's chunk index from its current sources. Returns the number of chunks. */
  public int reindexSubject(UUID subjectId) {
    synchronized (locks.computeIfAbsent(subjectId, k -> new Object())) {
      List<Chunk> pending = buildChunks(chunks.sources(subjectId));
      List<float[]> vectors = embeddings.embedDocuments(pending.stream().map(Chunk::content).toList());
      String model = vectors == null ? null : embeddings.modelId();
      List<Chunk> stored = IntStream.range(0, pending.size())
          .mapToObj(i -> {
            Chunk c = pending.get(i);
            return new Chunk(c.sourceType(), c.sourceId(), c.sourceTitle(), c.chunkIndex(), c.content(),
                vectors == null ? null : vectors.get(i), model);
          })
          .toList();
      chunks.replaceChunks(subjectId, stored);
      log.info("Indexed subject {}: {} chunks (embeddings: {})", subjectId, stored.size(), model == null ? "none" : model);
      return stored.size();
    }
  }

  static List<Chunk> buildChunks(List<Source> sources) {
    List<Chunk> out = new ArrayList<>();
    for (Source source : sources) {
      if (source.body() == null) continue;
      if ("syllabus".equals(source.type())) {
        int i = 0;
        for (TextChunker.Piece piece : TextChunker.syllabusPieces(source.body())) {
          out.add(new Chunk("syllabus", source.id(), piece.label(), i++, piece.text(), null, null));
        }
      } else if (source.body().strip().length() >= MIN_MATERIAL_CHARS) {
        int i = 0;
        for (String text : TextChunker.textChunks(source.body(), CHUNK_SIZE, CHUNK_OVERLAP)) {
          out.add(new Chunk("material", source.id(), source.title(), i++, text, null, null));
        }
      }
    }
    return out;
  }

  /** Returns the most relevant chunks for the question, indexing the subject first if needed. */
  public List<Retrieved> retrieve(UUID subjectId, String question) {
    List<Chunk> all = chunks.chunks(subjectId);
    if (all.isEmpty() && reindexSubject(subjectId) > 0) {
      all = chunks.chunks(subjectId);
    }
    if (all.isEmpty()) return List.of();

    String model = embeddings.modelId();
    boolean hasVectors = all.stream().anyMatch(c -> c.embedding() != null && model.equals(c.embeddingModel()));
    float[] queryVector = hasVectors ? embeddings.embedQuery(question) : null;
    return rank(question, queryVector, model, all, TOP_K);
  }

  static List<Retrieved> rank(String question, float[] queryVector, String model, List<Chunk> all, int k) {
    double[] keyword = Ranking.normalise(Ranking.bm25(question,
        all.stream().map(c -> c.sourceTitle() + "\n" + c.content()).toList()));
    double[] scores = new double[all.size()];
    for (int i = 0; i < all.size(); i++) {
      Chunk c = all.get(i);
      boolean semantic = queryVector != null && c.embedding() != null && Objects.equals(model, c.embeddingModel());
      scores[i] = semantic
          ? SEMANTIC_WEIGHT * Ranking.cosine(queryVector, c.embedding()) + (1 - SEMANTIC_WEIGHT) * keyword[i]
          : keyword[i];
    }
    boolean anySignal = java.util.Arrays.stream(scores).anyMatch(s -> s > 0);
    return IntStream.range(0, all.size())
        .boxed()
        // with no signal at all (e.g. "hi"), fall back to the course overview / first units
        .sorted(anySignal ? Comparator.comparingDouble((Integer i) -> scores[i]).reversed() : Comparator.naturalOrder())
        .limit(k)
        .map(i -> new Retrieved(all.get(i).sourceType(), all.get(i).sourceTitle(), all.get(i).content(), scores[i]))
        .toList();
  }
}
