// User & Role Types
export type Role = 'student' | 'teacher' | 'admin';

export interface User {
  id: string;
  name: string;
  email?: string;
  role: Role;
  avatar: string;
  createdAt?: Date | string;
}

export interface AuthResponse {
  token: string;
  user: User;
}

export interface UserSummary {
  id: string;
  name: string;
  email: string;
  role: Role;
  avatar: string;
}

export interface AdminStats {
  totalUsers: number;
  totalClasses: number;
  totalSubjects: number;
  totalQuestions: number;
  totalUnderstandingEntries: number;
}

export interface EnrolledUser {
  id: string;
  name: string;
  email: string;
  role: Role;
  avatar: string;
  enrollmentRole: string;
}

export interface ClassGroup {
  id: string;
  name: string;
  description?: string;
  createdBy: string;
  createdAt: Date | string;
}

// Subject/Course Types
export interface Course {
  id: string;
  classId?: string | null;
  title: string;
  description: string;
  materialUrl?: string;
  materialType?: 'pdf' | 'image' | 'text';
  textContent?: string;
  createdAt?: Date | string;
  createdBy?: string;
}

export interface CreateCourseInput {
  title: string;
  description: string;
  textContent?: string;
  file?: File | null;
}

export interface Syllabus {
  id: string;
  subjectId: string;
  fileName: string;
  contentType: string;
  status: string;
  errorMessage?: string;
  createdAt: Date | string;
  charCount?: number;
  isTruncated?: boolean;
}

export interface Material {
  id: string;
  subjectId: string;
  title: string;
  fileName: string;
  contentType: string;
  createdAt: Date | string;
}

export interface GeneratedContent {
  id: string;
  subjectId: string;
  syllabusId?: string;
  status: 'processing' | 'ready_for_review' | 'approved' | 'failed';
  contentJson: string;
  errorMessage?: string;
  createdAt: Date | string;
  updatedAt: Date | string;
}

/** Improvement 1 & 2: canonical topic extracted from approved generated content. */
export interface SyllabusTopic {
  id: string;
  subjectId: string;
  generatedContentId?: string;
  moduleTitle?: string;
  topicName: string;
  sortOrder: number;
  coveredOn?: string | null;  // ISO date string, null = not covered (improvement 2)
  createdAt: Date | string;
}

// Question & Reply Types
export interface Reply {
  id: string;
  questionId?: string;
  userId?: string;
  authorName: string;
  authorRole?: Role;
  role?: Role;
  content: string;
  timestamp: Date;
  createdAt?: Date | string;
}

export interface Question {
  id: string;
  courseId?: string;
  subjectId: string;
  userId: string;
  authorName: string;
  authorRole?: Role;
  content: string;
  timestamp: Date;
  createdAt?: Date | string;
  upvotes: number;
  isAnswered: boolean;
  replies: Reply[];
}

export interface Message {
  id: string;
  conversationId: string;
  senderId?: string;
  senderName?: string;
  senderType: 'user' | 'llm' | 'system';
  content: string;
  createdAt: Date | string;
}

export interface Conversation {
  id: string;
  subjectId?: string | null;
  ownerId: string;
  ownerName: string;
  title: string;
  scope: 'subject' | 'llm' | 'peer_global';
  createdAt: Date | string;
  messages: Message[];
}

export type UnderstandingLevel = 'lost' | 'basic' | 'okay' | 'confident' | 'mastered';

export interface UnderstandingEntry {
  id: string;
  subjectId: string;
  studentId: string;
  studentName: string;
  topic: string;
  topicId?: string | null;   // improvement 1: FK to syllabus_topics
  level: UnderstandingLevel;
  note?: string;
  tags: string[];
  createdAt: Date | string;
}

/** Improvement 3: weekly trend data point for charts. */
export interface WeeklyTrend {
  weekStart: string;
  averageScore: number;
  entryCount: number;
}

export interface UnderstandingAnalytics {
  averageScore: number;
  totalEntries: number;
  participationRate: number;                                    // improvement 3
  topics: Array<{ topic: string; averageScore: number; totalEntries: number }>;
  tags: Array<{ tag: string; count: number }>;
  recentLowEntries: UnderstandingEntry[];
  weeklyTrend: WeeklyTrend[];                                   // improvement 3
}

/** AI-generated teaching recommendations from understanding analytics. */
export interface QuizQuestion {
  question: string;
  options: string[];
}

export interface Quiz {
  id: string;
  topic: string;
  questions: QuizQuestion[];
}

export interface QuizQuestionResult extends QuizQuestion {
  chosenIndex: number | null;
  answerIndex: number;
  correct: boolean;
  explanation: string;
}

export interface QuizResult {
  quizId: string;
  topic: string;
  score: number;
  total: number;
  level: UnderstandingLevel;
  results: QuizQuestionResult[];
}

export interface TeachingInsights {
  summary: string;
  recommendations: Array<{ topic: string; issue: string; action: string }>;
}

// Context Types
export interface DataContextType {
  currentUser: User;
  isLoading: boolean;
  error: string | null;
  refresh: () => Promise<void>;
  courses: Course[];
  addCourse: (course: CreateCourseInput) => Promise<Course>;
  removeCourse: (courseId: string) => Promise<void>;
  questions: Question[];
  addQuestion: (courseId: string, content: string) => Promise<void>;
  addReply: (questionId: string, content: string) => Promise<void>;
  generatedContent: GeneratedContent[];
  approveGeneratedContent: (contentId: string) => Promise<void>;
  syllabi: Syllabus[];
  materials: Material[];
  conversations: Conversation[];
  startLlmConversation: (title: string) => Promise<Conversation>;
  sendConversationMessage: (conversationId: string, content: string) => Promise<void>;
  /** The AI answer currently being streamed in, if any. */
  streamingReply: { conversationId: string; text: string } | null;
  peerThreads: Conversation[];
  addPeerThread: (title: string) => Promise<void>;
  addPeerReply: (threadId: string, content: string) => Promise<void>;
  understandingEntries: UnderstandingEntry[];
  understandingAnalytics: UnderstandingAnalytics | null;
  submitUnderstanding: (payload: { topic: string; topicId?: string | null; level: UnderstandingLevel; note?: string; tags: string[] }) => Promise<void>;
  /** Improvement 1 & 2: canonical topics from approved generated content. */
  syllabusTopics: SyllabusTopic[];
  /** Improvement 2: teacher marks topic as covered. */
  coverTopic: (subjectId: string, topicId: string, coveredOn?: string) => Promise<SyllabusTopic>;
  /** Improvement 4: trigger LLM re-generation for a specific syllabus. */
  regenerateSyllabus: (subjectId: string, syllabusId: string) => Promise<void>;
  activeCourseId: string | null;
  setActiveCourseId: (id: string | null) => void;
}
