package com.quickquery.portal.data;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Storage for the retrieval index used by the subject AI assistant. */
@Repository
public class ChunkRepository {

  /** A source document to index: approved syllabus content or a teacher material. */
  public record Source(String type, UUID id, String title, String body) {}

  /** A stored chunk. {@code embedding} is null when no vector could be computed. */
  public record Chunk(String sourceType, UUID sourceId, String sourceTitle, int chunkIndex, String content,
                      float[] embedding, String embeddingModel) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;

  public ChunkRepository(JdbcTemplate jdbc, TransactionTemplate tx) {
    this.jdbc = jdbc;
    this.tx = tx;
  }

  /** Approved syllabus JSON (latest per syllabus) and text materials uploaded by staff. */
  public List<Source> sources(UUID subjectId) {
    List<Source> syllabus = jdbc.query("""
        select gc.id, coalesce(s.file_name, 'Syllabus') as title, gc.content_json::text as body
        from generated_content gc left join syllabi s on s.id = gc.syllabus_id
        where gc.subject_id = ? and gc.status = 'approved'
        order by gc.updated_at desc limit 5
        """, (rs, i) -> new Source("syllabus", rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body")),
        subjectId);
    List<Source> materials = jdbc.query("""
        select m.id, m.title, m.extracted_text as body
        from course_materials m join app_users u on u.id = m.uploaded_by
        where m.subject_id = ? and u.role in ('teacher', 'admin') and m.extracted_text is not null
        order by m.created_at desc
        """, (rs, i) -> new Source("material", rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body")),
        subjectId);
    return java.util.stream.Stream.concat(syllabus.stream(), materials.stream()).toList();
  }

  public List<Chunk> chunks(UUID subjectId) {
    return jdbc.query("""
        select source_type, source_id, source_title, chunk_index, content, embedding, embedding_model
        from content_chunks where subject_id = ?
        order by case source_type when 'syllabus' then 0 else 1 end, source_id, chunk_index
        """, (rs, i) -> {
          Array arr = rs.getArray("embedding");
          float[] vector = null;
          if (arr != null) {
            Object[] values = (Object[]) arr.getArray();
            vector = new float[values.length];
            for (int k = 0; k < values.length; k++) vector[k] = ((Number) values[k]).floatValue();
          }
          return new Chunk(rs.getString("source_type"), rs.getObject("source_id", UUID.class), rs.getString("source_title"),
              rs.getInt("chunk_index"), rs.getString("content"), vector, rs.getString("embedding_model"));
        }, subjectId);
  }

  /** Atomically replaces every chunk of the subject. */
  public void replaceChunks(UUID subjectId, List<Chunk> chunks) {
    tx.executeWithoutResult(status -> {
      jdbc.update("delete from content_chunks where subject_id = ?", subjectId);
      jdbc.batchUpdate("""
          insert into content_chunks (subject_id, source_type, source_id, source_title, chunk_index, content, embedding, embedding_model)
          values (?, ?, ?, ?, ?, ?, ?, ?)
          """, chunks, 200, (PreparedStatement ps, Chunk c) -> {
            ps.setObject(1, subjectId);
            ps.setString(2, c.sourceType());
            ps.setObject(3, c.sourceId());
            ps.setString(4, truncate(c.sourceTitle(), 300));
            ps.setInt(5, c.chunkIndex());
            ps.setString(6, c.content());
            if (c.embedding() == null) {
              ps.setNull(7, java.sql.Types.ARRAY);
            } else {
              Float[] boxed = new Float[c.embedding().length];
              for (int k = 0; k < boxed.length; k++) boxed[k] = c.embedding()[k];
              ps.setArray(7, ps.getConnection().createArrayOf("float4", boxed));
            }
            ps.setString(8, c.embeddingModel());
          });
    });
  }

  private static String truncate(String s, int max) {
    if (s == null) return "";
    return s.length() <= max ? s : s.substring(0, max);
  }
}
