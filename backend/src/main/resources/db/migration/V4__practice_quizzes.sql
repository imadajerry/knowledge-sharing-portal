-- ============================================================
-- V4: AI practice quizzes. A student generates a short multiple-choice
-- quiz on a syllabus topic; the graded score is also recorded as an
-- understanding check-in so it shows up in the teacher's analytics.
-- ============================================================

CREATE TABLE practice_quizzes (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  subject_id UUID NOT NULL REFERENCES subjects(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  topic VARCHAR(300) NOT NULL,
  topic_id UUID REFERENCES syllabus_topics(id) ON DELETE SET NULL,
  questions_json JSONB NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE quiz_attempts (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  quiz_id UUID NOT NULL REFERENCES practice_quizzes(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  answers_json JSONB NOT NULL,
  score INT NOT NULL,
  total INT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_practice_quizzes_subject_user ON practice_quizzes(subject_id, user_id);
CREATE INDEX idx_quiz_attempts_quiz ON quiz_attempts(quiz_id);
