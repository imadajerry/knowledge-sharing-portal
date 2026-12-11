-- ============================================================
-- V3: retrieval index for the subject AI assistant (RAG)
-- Approved syllabus content and teacher-uploaded materials are split into
-- chunks; each chunk may carry an embedding vector for semantic search.
-- ============================================================

CREATE TABLE content_chunks (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  subject_id UUID NOT NULL REFERENCES subjects(id) ON DELETE CASCADE,
  source_type VARCHAR(30) NOT NULL CHECK (source_type IN ('syllabus', 'material')),
  source_id UUID NOT NULL,
  source_title VARCHAR(300) NOT NULL,
  chunk_index INT NOT NULL,
  content TEXT NOT NULL,
  embedding REAL[],
  embedding_model VARCHAR(120),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_content_chunks_subject ON content_chunks(subject_id);
