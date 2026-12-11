package com.quickquery.portal.service;

import com.quickquery.portal.model.ApiDtos.UnderstandingAnalytics;
import com.quickquery.portal.model.ApiDtos.UnderstandingEntry;
import java.util.Locale;

/** Renders understanding analytics as compact, anonymised text for an LLM prompt. */
public final class AnalyticsReport {
  private AnalyticsReport() {}

  public static String describe(UnderstandingAnalytics a) {
    StringBuilder sb = new StringBuilder();
    sb.append(String.format(Locale.ROOT, "Overall average: %.1f / 5 from %d check-ins; participation %d%%.%n",
        a.averageScore(), a.totalEntries(), Math.round(a.participationRate() * 100)));
    sb.append("Topics, weakest first (average score, responses):\n");
    a.topics().stream().limit(12).forEach(t -> sb.append(String.format(Locale.ROOT, "- %s: %.1f (%d)%n",
        t.topic(), t.averageScore(), t.totalEntries())));
    if (!a.tags().isEmpty()) {
      sb.append("Most used tags: ");
      a.tags().stream().limit(10).forEach(t -> sb.append(t.tag()).append(" (").append(t.count()).append("), "));
      sb.setLength(sb.length() - 2);
      sb.append('\n');
    }
    if (!a.weeklyTrend().isEmpty()) {
      sb.append("Weekly average trend: ");
      a.weeklyTrend().forEach(w -> sb.append(String.format(Locale.ROOT, "%s %.1f; ", w.weekStart(), w.averageScore())));
      sb.append('\n');
    }
    if (!a.recentLowEntries().isEmpty()) {
      sb.append("Recent notes from students who felt lost or basic (anonymised):\n");
      for (UnderstandingEntry e : a.recentLowEntries()) {
        String note = e.note() == null ? "" : e.note().replaceAll("\\s+", " ").strip();
        if (note.length() > 200) note = note.substring(0, 200);
        sb.append("- [").append(e.level()).append("] ").append(e.topic());
        if (!note.isEmpty()) sb.append(": \"").append(note).append('"');
        if (!e.tags().isEmpty()) sb.append(" tags=").append(String.join(",", e.tags()));
        sb.append('\n');
      }
    }
    return sb.toString().strip();
  }
}
