package com.quickquery.portal.web;

import com.quickquery.portal.data.PortalRepository;
import com.quickquery.portal.data.QuizRepository;
import com.quickquery.portal.service.QuizService;
import com.quickquery.portal.model.ApiDtos.*;
import com.quickquery.portal.model.ApiUser;
import com.quickquery.portal.service.ContentGenerationService;
import com.quickquery.portal.service.FileStorageService;
import com.quickquery.portal.service.FileStorageService.StoredFile;
import com.quickquery.portal.service.OllamaService;
import com.quickquery.portal.service.AnalyticsReport;
import com.quickquery.portal.service.RetrievalService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class PortalController {
  private final PortalRepository repository;
  private final FileStorageService fileStorage;
  private final OllamaService ollama;
  private final ContentGenerationService contentGeneration;
  private final RetrievalService retrieval;
  private final QuizService quizService;
  private final QuizRepository quizRepository;

  public PortalController(PortalRepository repository, FileStorageService fileStorage, OllamaService ollama, ContentGenerationService contentGeneration, RetrievalService retrieval,
      QuizService quizService, QuizRepository quizRepository) {
    this.quizService = quizService;
    this.quizRepository = quizRepository;
    this.repository = repository;
    this.fileStorage = fileStorage;
    this.ollama = ollama;
    this.contentGeneration = contentGeneration;
    this.retrieval = retrieval;
  }

  @GetMapping("/classes")
  public List<ClassGroup> classes(@AuthenticationPrincipal ApiUser user) {
    return repository.listClasses(user);
  }

  @PostMapping("/classes")
  public ClassGroup createClass(@AuthenticationPrincipal ApiUser user, @Valid @RequestBody CreateClassRequest request) {
    requireTeacher(user);
    return repository.createClass(request.name(), request.description(), user.id());
  }

  @GetMapping("/subjects")
  public List<Subject> subjects(@AuthenticationPrincipal ApiUser user) {
    return repository.listSubjects(user);
  }

  @PostMapping("/subjects")
  public Subject createSubject(@AuthenticationPrincipal ApiUser user, @Valid @RequestBody CreateSubjectRequest request) {
    requireTeacher(user);
    Subject subject = repository.createSubject(request.classId(), request.title(), request.description(), user.id());
    repository.enroll(subject.id(), user.id(), "teacher");
    return subject;
  }

  @PostMapping("/subjects/{subjectId}/enrollments")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void enroll(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId, @Valid @RequestBody EnrollmentRequest request) {
    requireSubjectManager(user, subjectId);
    String role = request.role() == null || request.role().isBlank() ? "student" : request.role();
    if (!List.of("student", "teacher").contains(role)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid enrollment role");
    }
    repository.enroll(subjectId, request.userId(), role);
  }

  @GetMapping("/subjects/{subjectId}/enrollments")
  public List<EnrolledUser> enrollments(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectManager(user, subjectId);
    return repository.listEnrolledUsers(subjectId);
  }

  @DeleteMapping("/subjects/{subjectId}/enrollments/{userId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void unenroll(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId, @PathVariable UUID userId) {
    requireSubjectManager(user, subjectId);
    repository.unenroll(subjectId, userId);
  }

  @DeleteMapping("/subjects/{subjectId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteSubject(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectManager(user, subjectId);
    repository.deleteSubject(subjectId);
  }

  @GetMapping("/users")
  public List<UserSummary> users(@AuthenticationPrincipal ApiUser user, @RequestParam(required = false) String search) {
    requireTeacher(user);
    return repository.listUsers(search);
  }

  @PatchMapping("/admin/users/{userId}/role")
  public void updateUserRole(@AuthenticationPrincipal ApiUser user, @PathVariable UUID userId, @Valid @RequestBody UpdateRoleRequest request) {
    requireAdmin(user);
    if (!List.of("student", "teacher", "admin").contains(request.role())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid role");
    }
    repository.updateUserRole(userId, request.role());
  }

  @DeleteMapping("/admin/users/{userId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteUser(@AuthenticationPrincipal ApiUser user, @PathVariable UUID userId) {
    requireAdmin(user);
    repository.deleteUser(userId);
  }

  @GetMapping("/admin/stats")
  public AdminStats adminStats(@AuthenticationPrincipal ApiUser user) {
    requireAdmin(user);
    return repository.getAdminStats();
  }

  @PostMapping("/subjects/{subjectId}/syllabi")
  public Syllabus uploadSyllabus(
      @AuthenticationPrincipal ApiUser user,
      @PathVariable UUID subjectId,
      @RequestParam(required = false) MultipartFile file,
      @RequestParam(required = false) String textContent
  ) {
    requireSubjectManager(user, subjectId);
    Syllabus syllabus;
    if (file != null && !file.isEmpty()) {
      StoredFile storedFile = fileStorage.store(subjectId, file);
      syllabus = repository.saveSyllabus(subjectId, user.id(), storedFile.fileName(), storedFile.contentType(), storedFile.storagePath(), storedFile.extractedText(), "processing", null);
    } else if (textContent != null && !textContent.isBlank()) {
      syllabus = repository.saveSyllabus(subjectId, user.id(), "pasted-syllabus.txt", "text/plain", "inline", textContent, "processing", null);
    } else {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Syllabus file or text content is required");
    }
    // Fire LLM generation asynchronously — the request returns immediately
    contentGeneration.generateContentAsync(syllabus.id(), subjectId, repository.findSyllabusText(syllabus.id()).orElse(""));
    return syllabus;
  }

  @GetMapping("/subjects/{subjectId}/syllabi")
  public List<Syllabus> syllabi(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    return repository.listSyllabi(subjectId);
  }

  @PostMapping("/subjects/{subjectId}/materials")
  public Material uploadMaterial(
      @AuthenticationPrincipal ApiUser user,
      @PathVariable UUID subjectId,
      @RequestParam MultipartFile file,
      @RequestParam(required = false) String title
  ) {
    requireSubjectAccess(user, subjectId);
    StoredFile storedFile = fileStorage.store(subjectId, file);
    Material material = repository.saveMaterial(subjectId, user.id(), title == null || title.isBlank() ? storedFile.fileName() : title, storedFile.fileName(), storedFile.contentType(), storedFile.storagePath(), storedFile.extractedText());
    if (repository.canManageSubject(user, subjectId)) {
      retrieval.reindexSubjectAsync(subjectId);  // make the material searchable by the AI assistant
    }
    return material;
  }

  @GetMapping("/subjects/{subjectId}/materials")
  public List<Material> materials(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    return repository.listMaterials(subjectId);
  }

  @GetMapping("/subjects/{subjectId}/generated-content")
  public List<GeneratedContent> generatedContent(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    boolean canManage = repository.canManageSubject(user, subjectId);
    return repository.listGeneratedContent(subjectId).stream()
        .filter(content -> canManage || "approved".equals(content.status()))
        .toList();
  }

  @PutMapping("/generated-content/{contentId}")
  public GeneratedContent updateGeneratedContent(@AuthenticationPrincipal ApiUser user, @PathVariable UUID contentId, @RequestBody UpdateGeneratedContentRequest request) {
    UUID contentSubjectId = repository.findGeneratedContentSubjectId(contentId)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Generated content not found"));
    requireSubjectManager(user, contentSubjectId);
    GeneratedContent updated = repository.updateGeneratedContent(contentId, request.status(), request.contentJson());
    // Improvement 1: when approved, populate canonical syllabus_topics from content_json
    if ("approved".equals(updated.status())) {
      int count = repository.populateSyllabusTopics(contentId, updated.subjectId());
      log.debug("Populated {} syllabus topics for content={}", count, contentId);
    }
    retrieval.reindexSubjectAsync(updated.subjectId());  // keep the AI assistant's index in sync
    return updated;
  }

  /** Improvement 4: nested regenerate route scoped to subject (flat route still works). */
  @PostMapping("/subjects/{subjectId}/syllabi/{syllabusId}/regenerate")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void regenerateNested(@AuthenticationPrincipal ApiUser user,
      @PathVariable UUID subjectId, @PathVariable UUID syllabusId) {
    requireSubjectManager(user, subjectId);
    repository.findSyllabusSubjectId(syllabusId)
        .filter(sid -> sid.equals(subjectId))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Syllabus not found in this subject"));
    contentGeneration.generateContentAsync(syllabusId, subjectId, repository.findSyllabusText(syllabusId).orElse(""));
  }

  @PostMapping("/syllabi/{syllabusId}/regenerate")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void regenerate(@AuthenticationPrincipal ApiUser user, @PathVariable UUID syllabusId) {
    UUID subjectId = repository.findSyllabusSubjectId(syllabusId)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Syllabus not found"));
    requireSubjectManager(user, subjectId);
    contentGeneration.generateContentAsync(syllabusId, subjectId, repository.findSyllabusText(syllabusId).orElse(""));
  }

  // Improvement 1 & 2: syllabus topics
  @GetMapping("/subjects/{subjectId}/syllabus-topics")
  public List<SyllabusTopic> syllabusTopics(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    return repository.listSyllabusTopics(subjectId);
  }

  /** Improvement 2: teacher marks a topic as covered. Body: {"coveredOn":"2024-01-15"} (or null to uncover). */
  @PatchMapping("/subjects/{subjectId}/syllabus-topics/{topicId}/cover")
  public SyllabusTopic coverTopic(@AuthenticationPrincipal ApiUser user,
      @PathVariable UUID subjectId, @PathVariable UUID topicId,
      @RequestBody(required = false) Map<String, String> body) {
    requireSubjectManager(user, subjectId);
    LocalDate date = (body != null && body.containsKey("coveredOn") && body.get("coveredOn") != null)
        ? LocalDate.parse(body.get("coveredOn"))
        : LocalDate.now();
    return repository.coverTopic(subjectId, topicId, date)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found in this subject"));
  }

  @GetMapping("/subjects/{subjectId}/questions")
  public List<Question> questions(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    return repository.listQuestions(subjectId);
  }

  @PostMapping("/subjects/{subjectId}/questions")
  public Question createQuestion(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId, @Valid @RequestBody CreateTextRequest request) {
    requireSubjectAccess(user, subjectId);
    return repository.createQuestion(subjectId, user.id(), request.content());
  }

  @PostMapping("/questions/{questionId}/replies")
  public Reply reply(@AuthenticationPrincipal ApiUser user, @PathVariable UUID questionId, @Valid @RequestBody CreateTextRequest request) {
    UUID subjectId = repository.findQuestionSubjectId(questionId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found"));
    requireSubjectAccess(user, subjectId);
    return repository.addReply(questionId, user.id(), request.content());
  }

  @GetMapping("/subjects/{subjectId}/conversations")
  public List<Conversation> conversations(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    return repository.listConversations(subjectId, user.id(), isTeacher(user) || isAdmin(user));
  }

  @PostMapping("/subjects/{subjectId}/conversations")
  public Conversation createConversation(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId, @Valid @RequestBody CreateConversationRequest request) {
    requireSubjectAccess(user, subjectId);
    String scope = request.scope() == null || request.scope().isBlank() ? "llm" : request.scope();
    if (!scope.equals("llm") && !scope.equals("subject")) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Subject conversations must use scope subject or llm");
    }
    return repository.createConversation(subjectId, user.id(), request.title(), scope);
  }

  @PostMapping("/conversations/{conversationId}/messages")
  public Message addMessage(@AuthenticationPrincipal ApiUser user, @PathVariable UUID conversationId, @Valid @RequestBody CreateTextRequest request) {
    Conversation conversation = writableConversation(user, conversationId);
    Message userMessage = repository.addMessage(conversationId, user.id(), "user", request.content());
    if ("llm".equals(conversation.scope())) {
      String subjectTitle = repository.findSubject(conversation.subjectId())
          .map(s -> s.title()).orElse(null);
      List<OllamaService.Turn> history = conversation.messages().stream()
          .map(m -> new OllamaService.Turn(m.senderType(), m.content()))
          .toList();
      String answer = ollama.answerStudentQuestion(
          request.content(), subjectTitle,
          retrieval.retrieve(conversation.subjectId(), request.content()),
          history);
      repository.addMessage(conversationId, null, "llm", answer);
    }
    return userMessage;
  }

  /**
   * Like {@link #addMessage} for AI conversations, but streams the answer as Server-Sent Events:
   * {@code token} events carry {"t": "<text>"} pieces, then {@code done} carries the saved
   * assistant message (or {@code error} carries {"message"}).
   */
  @PostMapping(value = "/conversations/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter streamMessage(@AuthenticationPrincipal ApiUser user, @PathVariable UUID conversationId,
      @Valid @RequestBody CreateTextRequest request, HttpServletResponse response) {
    Conversation conversation = writableConversation(user, conversationId);
    if (!"llm".equals(conversation.scope())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only AI conversations can be streamed");
    }
    repository.addMessage(conversationId, user.id(), "user", request.content());
    response.setHeader("X-Accel-Buffering", "no");  // let nginx pass events through immediately
    response.setHeader("Cache-Control", "no-cache");
    SseEmitter emitter = new SseEmitter(300_000L);
    STREAM_EXECUTOR.execute(() -> {
      try {
        String subjectTitle = repository.findSubject(conversation.subjectId()).map(s -> s.title()).orElse(null);
        List<OllamaService.Turn> history = conversation.messages().stream()
            .map(m -> new OllamaService.Turn(m.senderType(), m.content()))
            .toList();
        String answer = ollama.streamStudentAnswer(request.content(), subjectTitle,
            retrieval.retrieve(conversation.subjectId(), request.content()), history,
            piece -> send(emitter, "token", Map.of("t", piece)));
        Message saved = repository.addMessage(conversationId, null, "llm", answer);
        send(emitter, "done", saved);
        emitter.complete();
      } catch (ClientGoneException gone) {
        log.debug("Client left the stream for conversation {}", conversationId);
      } catch (Exception e) {
        log.warn("Streaming answer failed for conversation {}: {}", conversationId, e.getMessage());
        try {
          send(emitter, "error", Map.of("message", "The AI assistant hit an error. Please try again."));
          emitter.complete();
        } catch (ClientGoneException ignored) {
          // nothing to tell
        }
      }
    });
    return emitter;
  }

  private static final java.util.concurrent.ExecutorService STREAM_EXECUTOR =
      java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();

  private static final class ClientGoneException extends RuntimeException {
    ClientGoneException(Throwable cause) { super(cause); }
  }

  private static void send(SseEmitter emitter, String event, Object data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    } catch (Exception e) {
      throw new ClientGoneException(e);
    }
  }

  private Conversation writableConversation(ApiUser user, UUID conversationId) {
    Conversation conversation = repository.getConversation(conversationId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
    if (!"peer_global".equals(conversation.scope())) {
      requireSubjectAccess(user, conversation.subjectId());
      if ("llm".equals(conversation.scope()) && !user.id().equals(conversation.ownerId())
          && !repository.canManageSubject(user, conversation.subjectId())) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This AI conversation belongs to another user");
      }
    }
    return conversation;
  }

  @GetMapping("/peer-threads")
  public List<Conversation> peerThreads() {
    return repository.listPeerThreads();
  }

  @PostMapping("/peer-threads")
  public Conversation createPeerThread(@AuthenticationPrincipal ApiUser user, @Valid @RequestBody CreateConversationRequest request) {
    if (!"student".equals(user.role())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only students can create peer threads");
    }
    Conversation conversation = repository.createConversation(null, user.id(), request.title(), "peer_global");
    if (request.scope() != null && !request.scope().isBlank()) {
      repository.addMessage(conversation.id(), user.id(), "user", request.scope());
    }
    return repository.getConversation(conversation.id()).orElse(conversation);
  }

  @PostMapping("/peer-threads/{threadId}/replies")
  public Message replyPeerThread(@AuthenticationPrincipal ApiUser user, @PathVariable UUID threadId, @Valid @RequestBody CreateTextRequest request) {
    Conversation conversation = repository.getConversation(threadId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Peer thread not found"));
    if (!"peer_global".equals(conversation.scope())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not a peer thread");
    }
    return repository.addMessage(threadId, user.id(), "user", request.content());
  }

  @PostMapping("/subjects/{subjectId}/understanding")
  public UnderstandingEntry submitUnderstanding(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId, @Valid @RequestBody UnderstandingRequest request) {
    requireSubjectAccess(user, subjectId);
    if (!List.of("lost", "basic", "okay", "confident", "mastered").contains(request.level())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid understanding level");
    }
    // Improvement 1: pass topicId (nullable) so entry links to a canonical syllabus topic
    return repository.createUnderstanding(subjectId, user.id(), request.topic(), request.topicId(), request.level(), request.note(), request.tags());
  }

  /** AI-generated teaching recommendations from the class's understanding data. */
  @PostMapping("/subjects/{subjectId}/analytics/insights")
  public Map<String, Object> teachingInsights(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectManager(user, subjectId);
    UnderstandingAnalytics analytics = repository.analytics(subjectId);
    if (analytics.totalEntries() == 0) {
      return Map.of("summary", "No understanding check-ins yet. Insights appear once students start rating topics.",
          "recommendations", List.of());
    }
    String subjectTitle = repository.findSubject(subjectId).map(s -> s.title()).orElse(null);
    List<RetrievalService.Retrieved> context = analytics.topics().stream().limit(3)
        .flatMap(t -> retrieval.retrieve(subjectId, t.topic()).stream().limit(1))
        .collect(java.util.stream.Collectors.toMap(RetrievalService.Retrieved::content, r -> r, (x, y) -> x, java.util.LinkedHashMap::new))
        .values().stream().toList();
    var insights = ollama.teachingInsights(subjectTitle, AnalyticsReport.describe(analytics), context);
    if (insights == null) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The AI model is not available right now. Please try again later.");
    }
    return Map.of(
        "summary", insights.path("summary").asText(""),
        "recommendations", new tools.jackson.databind.ObjectMapper().convertValue(insights.path("recommendations"), List.class));
  }

  /** AI practice quiz on a topic, grounded in the subject's approved content. Answers stay on the server. */
  @PostMapping("/subjects/{subjectId}/quizzes")
  public QuizService.QuizView createQuiz(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId,
      @RequestBody CreateQuizRequest request) {
    requireSubjectAccess(user, subjectId);
    return quizService.create(subjectId, user.id(), request.topic(), request.topicId(), request.count());
  }

  @PostMapping("/quizzes/{quizId}/attempts")
  public QuizService.QuizResult submitQuiz(@AuthenticationPrincipal ApiUser user, @PathVariable UUID quizId,
      @RequestBody SubmitQuizRequest request) {
    QuizRepository.StoredQuiz quiz = quizRepository.find(quizId)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Quiz not found"));
    requireSubjectAccess(user, quiz.subjectId());
    return quizService.grade(quiz, user.id(), request.answers());
  }

  public record CreateQuizRequest(String topic, UUID topicId, Integer count) {}
  public record SubmitQuizRequest(List<Integer> answers) {}

  @GetMapping("/subjects/{subjectId}/understanding/me")
  public List<UnderstandingEntry> myUnderstanding(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectAccess(user, subjectId);
    return repository.listMyUnderstanding(subjectId, user.id());
  }

  @GetMapping("/subjects/{subjectId}/analytics/understanding")
  public UnderstandingAnalytics understandingAnalytics(@AuthenticationPrincipal ApiUser user, @PathVariable UUID subjectId) {
    requireSubjectManager(user, subjectId);
    return repository.analytics(subjectId);
  }

  // Content generation is now handled asynchronously by ContentGenerationService

  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PortalController.class);

  private void ensureSubject(UUID subjectId) {
    repository.findSubject(subjectId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Subject not found"));
  }

  private void requireSubjectAccess(ApiUser user, UUID subjectId) {
    ensureSubject(subjectId);
    if (!repository.canAccessSubject(user, subjectId)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this subject");
    }
  }

  /** Teacher/admin who owns or teaches this subject (admins manage every subject). */
  private void requireSubjectManager(ApiUser user, UUID subjectId) {
    ensureSubject(subjectId);
    if (!repository.canManageSubject(user, subjectId)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not a teacher of this subject");
    }
  }

  private void requireTeacher(ApiUser user) {
    if (!isTeacher(user) && !isAdmin(user)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Teacher or admin role required");
    }
  }

  private void requireAdmin(ApiUser user) {
    if (!isAdmin(user)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
    }
  }

  private boolean isTeacher(ApiUser user) {
    return "teacher".equals(user.role());
  }

  private boolean isAdmin(ApiUser user) {
    return "admin".equals(user.role());
  }
}
