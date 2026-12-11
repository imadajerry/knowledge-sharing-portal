# Symposium

Full-stack learning portal with a React/Vite frontend and a Java Spring Boot backend. The app supports role-based access, subjects/classes, syllabus upload, Ollama-assisted content generation, subject Q&A, LLM dialogs, understanding analytics, and lightweight student peer threads.

## Stack

- Frontend: React 19, TypeScript, Vite, Tailwind CSS
- Backend: Java 21, Spring Boot 3, Spring Security, JDBC
- Database: PostgreSQL with Flyway migrations
- LLM: Ollama-compatible local model API
- Auth: JWT bearer tokens
- File storage: local disk for v1

## Prerequisites

- Node.js and npm
- Java 21
- Maven 3.9+
- PostgreSQL 15+
- Ollama running locally if you want live LLM generation

## Backend Setup

Create a PostgreSQL database:

```powershell
createdb symposium_portal
```

Run the backend:

```powershell
cd backend
mvn spring-boot:run
```

Default backend URL:

```text
http://localhost:8080/api
```

Useful environment variables:

```text
DB_URL=jdbc:postgresql://localhost:5432/symposium_portal
DB_USERNAME=postgres
DB_PASSWORD=postgres
JWT_SECRET=change-this-development-secret-at-least-32-characters
UPLOAD_DIR=uploads
OLLAMA_URL=http://localhost:11434
OLLAMA_MODEL=llama3.1
CORS_ORIGINS=http://localhost:5173
```

Flyway creates the schema automatically on backend startup. Outside production (`APP_ENV` is not `production`), demo users are seeded when the database is empty:

```text
Student: alex@student.com / student123
Teacher: sarah@symposium.edu / teacher123
Admin: admin@symposium.edu / admin123
```

Public sign-up creates student accounts only. To get an admin account in production, sign up, set `ADMIN_EMAILS=<your email>` and restart the backend; then promote teachers from the admin dashboard.

## AI Setup

The backend uses Google Gemini when `GEMINI_API_KEY` is set, and a local Ollama server otherwise.

| Variable | Default | Purpose |
| --- | --- | --- |
| `GEMINI_API_KEY` | (empty) | Enables Gemini for generation and embeddings |
| `GEMINI_MODEL` | `gemini-flash-latest` | Syllabus extraction, Q&A and teaching tips |
| `GEMINI_EMBEDDING_MODEL` | `gemini-embedding-001` | Embeddings for the AI assistant's search |
| `OLLAMA_URL` | `http://localhost:11434` | Local model server |
| `OLLAMA_MODEL` | `llama3.1` | Local generation model |
| `OLLAMA_EMBEDDING_MODEL` | `nomic-embed-text` | Local embedding model |
| `OLLAMA_VISION_MODEL` | (empty) | Optional local vision model (e.g. `llava`) to read images without Gemini |
| `GEMINI_BASE_URL` | `https://generativelanguage.googleapis.com` | Override only for a proxy or tests |
| `AI_RATE_LIMIT_PER_MINUTE` | `20` | AI requests allowed per user per minute |

For Ollama, pull both models:

```powershell
ollama pull llama3.1
ollama pull nomic-embed-text
ollama serve
```

How the AI features work:

- **Syllabus extraction** processes the whole document. Long syllabi are split at Unit/Module headings, extracted part by part and merged. If the model fails, the syllabus is marked `failed` with the reason shown in the UI.
- **Subject AI assistant** uses retrieval-augmented generation. Approved syllabus units and teacher-uploaded materials are chunked and embedded (`content_chunks` table), questions are matched with hybrid semantic + keyword (BM25) search, and answers cite their sources. Without an embedding model it falls back to keyword search.
- **AI teaching tips** turn the anonymised class understanding data into per-topic recommendations for teachers.
- **Streaming answers**: the assistant's reply appears word by word (`POST /api/conversations/{id}/messages/stream`, Server-Sent Events). Behind your own reverse proxy, keep response buffering off for `/api/` (the backend sends `X-Accel-Buffering: no` for nginx).
- **Practice quizzes**: students pick a topic and get a multiple-choice quiz written from the approved course content. Answers are graded on the server and the score is saved as an understanding check-in (tag `practice-quiz`), so it feeds the teacher analytics.
- **Reading scanned files**: scanned PDFs and images are transcribed with Gemini vision (or `OLLAMA_VISION_MODEL`), and `.docx` text is extracted, so they can be used for syllabus generation and the assistant.

### Evaluating AI quality

`mvn test` runs offline checks on the fixtures in `backend/src/test/resources/eval`. To measure extraction and retrieval quality against a real model:

```powershell
$env:SYMPOSIUM_LIVE_EVAL="1"; $env:GEMINI_API_KEY="..."; mvn test -Dtest=LiveModelEvalTest
```

## Frontend Setup

Install dependencies:

```powershell
cd frontend
npm install
```

Create `.env.development` or update the existing file:

```text
VITE_API_URL=http://localhost:8080/api
VITE_APP_ENV=development
VITE_ENABLE_DEBUG=true
```

Run the frontend:

```powershell
cd frontend
npm run dev
```

Default frontend URL:

```text
http://localhost:5173
```

## Implemented Backend APIs

- `GET /api/health`
- `POST /api/auth/register`
- `POST /api/auth/login`
- `GET /api/me`
- `GET /api/classes`
- `POST /api/classes`
- `GET /api/subjects`
- `POST /api/subjects`
- `POST /api/subjects/{subjectId}/enrollments`
- `POST /api/subjects/{subjectId}/syllabi`
- `GET /api/subjects/{subjectId}/syllabi`
- `POST /api/subjects/{subjectId}/materials`
- `GET /api/subjects/{subjectId}/materials`
- `GET /api/subjects/{subjectId}/generated-content`
- `PATCH /api/generated-content/{contentId}`
- `POST /api/syllabi/{syllabusId}/regenerate`
- `GET /api/subjects/{subjectId}/questions`
- `POST /api/subjects/{subjectId}/questions`
- `POST /api/questions/{questionId}/replies`
- `GET /api/subjects/{subjectId}/conversations`
- `POST /api/subjects/{subjectId}/conversations`
- `POST /api/conversations/{conversationId}/messages`
- `GET /api/peer-threads`
- `POST /api/peer-threads`
- `POST /api/peer-threads/{threadId}/replies`
- `POST /api/subjects/{subjectId}/understanding`
- `GET /api/subjects/{subjectId}/understanding/me`
- `GET /api/subjects/{subjectId}/analytics/understanding`

## Verification

Frontend type check:

```powershell
cd frontend
npx tsc -b
```

Frontend production build:

```powershell
cd frontend
npm run build
```

Backend tests/build:

```powershell
cd backend
mvn test
```

## Current Limitations

- PDF and image text extraction are placeholders. Add Apache PDFBox and OCR when richer document ingestion is needed.
- LLM processing is synchronous for v1. Move syllabus processing to a background job queue before production use.
- Local disk file storage is suitable for development only.
- Peer threads are intentionally minimal and do not include advanced moderation or real-time updates.
- Generated content requires teacher approval before students see it as approved material.
