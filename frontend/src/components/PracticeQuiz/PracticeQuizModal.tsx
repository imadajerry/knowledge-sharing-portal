import React, { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import classNames from 'classnames';
import { CheckCircle2, Loader2, RotateCcw, Sparkles, X, XCircle } from 'lucide-react';
import type { Quiz, QuizResult } from '../../types';
import { api } from '../../utils/api';

interface PracticeQuizModalProps {
  subjectId: string;
  topic: string;
  topicId: string | null;
  onClose: () => void;
  /** Called after grading; the score is also saved as an understanding check-in. */
  onGraded?: (result: QuizResult) => void;
}

const LETTERS = ['A', 'B', 'C', 'D'];

const PracticeQuizModal: React.FC<PracticeQuizModalProps> = ({ subjectId, topic, topicId, onClose, onGraded }) => {
  const [quiz, setQuiz] = useState<Quiz | null>(null);
  const [answers, setAnswers] = useState<Array<number | null>>([]);
  const [result, setResult] = useState<QuizResult | null>(null);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    setResult(null);
    api.createQuiz(subjectId, { topic, topicId })
      .then((q) => {
        if (cancelled) return;
        setQuiz(q);
        setAnswers(q.questions.map(() => null));
      })
      .catch((err) => !cancelled && setError(err instanceof Error ? err.message : 'Could not create a quiz.'))
      .finally(() => !cancelled && setLoading(false));
    return () => { cancelled = true; };
  }, [subjectId, topic, topicId, attempt]);

  const answeredAll = answers.length > 0 && answers.every((a) => a !== null);

  const submit = async () => {
    if (!quiz) return;
    setSubmitting(true);
    setError(null);
    try {
      const graded = await api.submitQuiz(quiz.id, answers);
      setResult(graded);
      onGraded?.(graded);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not submit the quiz.');
    } finally {
      setSubmitting(false);
    }
  };

  // Portal to <body> so the overlay isn't trapped inside the (transformed) glass panel.
  return createPortal(
    <div className="fixed inset-0 bg-black/50 backdrop-blur-sm flex items-center justify-center z-50 p-4" role="dialog" aria-modal="true">
      <div className="bg-white rounded-2xl shadow-xl w-full max-w-2xl max-h-[90vh] flex flex-col">
        <div className="flex items-start justify-between gap-3 p-5 border-b border-gray-100">
          <div>
            <p className="text-xs font-semibold uppercase tracking-wide text-purple-600 flex items-center gap-1">
              <Sparkles className="w-3.5 h-3.5" /> Practice quiz
            </p>
            <h2 className="text-lg font-bold text-gray-800 mt-0.5">{topic}</h2>
          </div>
          <button onClick={onClose} className="p-1.5 rounded-lg text-gray-400 hover:text-gray-600 hover:bg-gray-100" aria-label="Close">
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-5 space-y-5">
          {loading && (
            <div className="flex flex-col items-center justify-center py-12 text-gray-500 gap-3">
              <Loader2 className="w-6 h-6 animate-spin text-purple-500" />
              <p className="text-sm">Writing questions from your course material…</p>
            </div>
          )}

          {error && <p className="text-sm text-red-600 bg-red-50 border border-red-100 rounded-lg px-3 py-2">{error}</p>}

          {result && (
            <div className={classNames('rounded-xl p-4 border',
              result.score / result.total >= 0.7 ? 'bg-green-50 border-green-200' : result.score / result.total >= 0.5 ? 'bg-yellow-50 border-yellow-200' : 'bg-red-50 border-red-200')}>
              <p className="text-2xl font-bold text-gray-800">{result.score} / {result.total}</p>
              <p className="text-sm text-gray-600 mt-1">
                Saved to your understanding check-ins as <span className="font-semibold capitalize">{result.level}</span>, so your teacher sees which topics need more work.
              </p>
            </div>
          )}

          {!loading && quiz && quiz.questions.map((q, qi) => {
            const graded = result?.results[qi];
            return (
              <div key={qi} className="space-y-2">
                <p className="font-medium text-gray-800 text-sm">{qi + 1}. {q.question}</p>
                <div className="grid gap-2">
                  {q.options.map((option, oi) => {
                    const chosen = answers[qi] === oi;
                    const isAnswer = graded && graded.answerIndex === oi;
                    const isWrongChoice = graded && chosen && !graded.correct;
                    return (
                      <button
                        key={oi}
                        type="button"
                        disabled={!!result}
                        onClick={() => setAnswers((prev) => prev.map((a, i) => (i === qi ? oi : a)))}
                        className={classNames(
                          'text-left text-sm rounded-lg border px-3 py-2 flex items-start gap-2 transition-colors',
                          isAnswer ? 'border-green-400 bg-green-50'
                            : isWrongChoice ? 'border-red-300 bg-red-50'
                            : chosen ? 'border-purple-400 bg-purple-50'
                            : 'border-gray-200 hover:bg-gray-50',
                          result && 'cursor-default'
                        )}
                      >
                        <span className="font-semibold text-gray-500 w-4 shrink-0">{LETTERS[oi]}</span>
                        <span className="flex-1">{option}</span>
                        {isAnswer && <CheckCircle2 className="w-4 h-4 text-green-600 shrink-0" />}
                        {isWrongChoice && <XCircle className="w-4 h-4 text-red-500 shrink-0" />}
                      </button>
                    );
                  })}
                </div>
                {graded?.explanation && (
                  <p className="text-xs text-gray-600 bg-gray-50 rounded-lg px-3 py-2">{graded.explanation}</p>
                )}
              </div>
            );
          })}
        </div>

        <div className="p-4 border-t border-gray-100 flex justify-end gap-2">
          {result || (error && !quiz) ? (
            <>
              <button onClick={() => setAttempt((n) => n + 1)} className="btn-secondary text-sm px-4 py-2 rounded-xl flex items-center gap-1.5">
                <RotateCcw className="w-4 h-4" /> New quiz
              </button>
              <button onClick={onClose} className="btn-primary text-sm px-4 py-2 rounded-xl">Done</button>
            </>
          ) : (
            <button
              onClick={submit}
              disabled={!answeredAll || submitting || loading}
              className="btn-primary text-sm px-4 py-2 rounded-xl flex items-center gap-1.5 disabled:opacity-50"
            >
              {submitting && <Loader2 className="w-4 h-4 animate-spin" />}
              {answeredAll ? 'Check answers' : 'Answer every question'}
            </button>
          )}
        </div>
      </div>
    </div>,
    document.body
  );
};

export default PracticeQuizModal;
