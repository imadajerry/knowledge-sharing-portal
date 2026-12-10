package com.quickquery.portal.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Scoring helpers for retrieval: BM25 keyword relevance and cosine similarity. */
final class Ranking {
  private static final Set<String> STOP_WORDS = Set.of(
      "a", "an", "the", "is", "are", "was", "were", "be", "been", "being", "have", "has", "had",
      "do", "does", "did", "will", "would", "could", "should", "what", "how", "why", "when", "where",
      "who", "which", "that", "this", "these", "those", "i", "me", "my", "you", "your", "we", "our",
      "in", "on", "at", "to", "of", "and", "or", "but", "not", "for", "with", "can", "please",
      "explain", "about", "tell", "it", "its", "as", "by", "from", "into", "than", "then", "there");

  private Ranking() {}

  static List<String> tokens(String text) {
    if (text == null) return List.of();
    List<String> out = new ArrayList<>();
    for (String t : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
      if (t.length() > 1 && !STOP_WORDS.contains(t)) out.add(stem(t));
    }
    return out;
  }

  /** Very light suffix stripping so "networks"/"network", "learning"/"learn" match. */
  private static String stem(String t) {
    if (t.length() > 5 && t.endsWith("ing")) return t.substring(0, t.length() - 3);
    if (t.length() > 4 && t.endsWith("ies")) return t.substring(0, t.length() - 3) + "y";
    if (t.length() > 3 && t.endsWith("s") && !t.endsWith("ss")) return t.substring(0, t.length() - 1);
    return t;
  }

  /** BM25 scores of every document for the query (k1 = 1.2, b = 0.75). */
  static double[] bm25(String query, List<String> documents) {
    int n = documents.size();
    double[] scores = new double[n];
    if (n == 0) return scores;
    List<String> queryTerms = tokens(query).stream().distinct().toList();
    if (queryTerms.isEmpty()) return scores;

    List<Map<String, Integer>> tfs = new ArrayList<>(n);
    Map<String, Integer> df = new HashMap<>();
    double totalLength = 0;
    int[] lengths = new int[n];
    for (int i = 0; i < n; i++) {
      List<String> toks = tokens(documents.get(i));
      lengths[i] = toks.size();
      totalLength += toks.size();
      Map<String, Integer> tf = new HashMap<>();
      for (String t : toks) tf.merge(t, 1, Integer::sum);
      tfs.add(tf);
      for (String t : tf.keySet()) df.merge(t, 1, Integer::sum);
    }
    double avgLength = Math.max(1, totalLength / n);
    double k1 = 1.2, b = 0.75;
    for (int i = 0; i < n; i++) {
      double s = 0;
      for (String term : queryTerms) {
        int f = tfs.get(i).getOrDefault(term, 0);
        if (f == 0) continue;
        int d = df.getOrDefault(term, 0);
        double idf = Math.log(1 + (n - d + 0.5) / (d + 0.5));
        s += idf * (f * (k1 + 1)) / (f + k1 * (1 - b + b * lengths[i] / avgLength));
      }
      scores[i] = s;
    }
    return scores;
  }

  static double cosine(float[] a, float[] b) {
    if (a == null || b == null || a.length != b.length || a.length == 0) return 0;
    double dot = 0, na = 0, nb = 0;
    for (int i = 0; i < a.length; i++) {
      dot += a[i] * b[i];
      na += a[i] * a[i];
      nb += b[i] * b[i];
    }
    return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
  }

  /** Scales scores into [0, 1] by the maximum (all zeros stay zero). */
  static double[] normalise(double[] scores) {
    double max = Arrays.stream(scores).max().orElse(0);
    if (max <= 0) return new double[scores.length];
    double[] out = new double[scores.length];
    for (int i = 0; i < scores.length; i++) out[i] = Math.max(0, scores[i]) / max;
    return out;
  }
}
