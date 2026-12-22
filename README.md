# CV Checker

A job-application assistant: upload your CV as a PDF, pick an LLM served by
[OpenRouter](https://openrouter.ai), and the app scores how well the CV matches a job posting, shows
the gaps, and suggests concrete changes. Once you approve the edits, it renders a new ATS-friendly
PDF. Analyses and skill gaps are stored locally in SQLite; the CV and posting text are sent to the
selected OpenRouter model.

![Analysis view](assets/screenshots/analysis.png)

## Features

- **Match score** — a 0–100 score, a summary, matched/missing keywords, and the posting's
  requirements (must-have / nice-to-have / soft) with evidence quoted from the CV.
- **Review-before-rewrite** — the LLM proposes concrete edits (section, before/after, priority).
  Nothing is rewritten without your approval, and the model may not invent experience.
- **New PDF** — the improved CV is rendered from scratch with a single-page ATS template
  (selectable text, full Polish character set, no graphics or tables).
- **Posting from text or a link** — paste the description or provide a URL; the server fetches and
  cleans the page itself (JSON-LD → static HTML → headless render).
- **Skill gaps** — missing skills from every analysis are aggregated, grouped by synonym, and
  ranked by importance; selected skills can drive a standalone CV build.
- **Live updates** — a single SSE stream (`/api/events`) keeps the analyses, model status, and CV
  in sync across open tabs.
- **Persistence** — analyses and skill gaps are stored in a local SQLite database.

![Review changes](assets/screenshots/review.png)
![Skill gaps](assets/screenshots/gaps.png)

## How it works

1. Upload your CV once (a PDF with a text layer, max 5 MB). The backend extracts the text
   immediately.
2. Select the active model in OpenRouter (the model list comes from the OpenRouter catalog).
3. Add a job posting — either paste the text or provide a link.
4. The pipeline runs asynchronously: fetch posting → evaluate → **pause for your approval** →
   rewrite the CV → generate the PDF.
5. Tick the suggested changes and click “Apply selected changes”. Download the result from the
   analysis card.

## Requirements

| Tool | Version |
|---|---|
| Java JDK | 21+ (developed and tested on JDK 25) |
| Node.js | 22.22+ / 24.15+ / 26+ (Angular 22) |
| npm | 11+ |
| OpenRouter | API key (`OPENROUTER_API_KEY`) and network access |
| Docker + Compose | optional, for running everything in containers |

Maven is not required — the repo includes `./mvnw`. Set `OPENROUTER_API_KEY`; the model list comes
from `https://openrouter.ai/api/v1/models`.

## Run (dev)

### 1. Backend (`:8080`)

```bash
cd backend
./mvnw spring-boot:run
```

The backend auto-loads the repo-root `.env` (`spring.config.import`), so `OPENROUTER_API_KEY` and
`LLM_MODEL` from `.env` are picked up without exporting them. You can still override them inline:

```bash
OPENROUTER_API_KEY=<key> LLM_MODEL=<model-id> ./mvnw spring-boot:run
```

`<model-id>` is an OpenRouter model slug from the `GET /api/v1/models` response (e.g.
`openai/gpt-4o-mini`). You can also select a model later in the UI, in which case `LLM_MODEL` is not
required.

### 2. Frontend (`:4200`)

```bash
cd frontend
npm install
npm run start
```

Open <http://localhost:4200>. The dev server proxies `/api` to `http://localhost:8080`. If port
4200 is taken: `npm run start -- --port 4300`.

### 3. First steps

1. Upload your CV (drag a PDF or click “Choose a file”).
2. Pick a model in the top bar — its status must be green (“active model”).
3. Click **New analysis**, paste a posting or provide a link, and start the analysis.

## Run with Docker

Set `OPENROUTER_API_KEY` in `.env`; the backend calls OpenRouter directly.

```bash
cp .env.example .env     # set OPENROUTER_API_KEY and (optionally) LLM_MODEL
docker compose up --build
```

Frontend: <http://localhost:4200>, backend: `http://localhost:8080`. The SQLite database lives in
the `backend-data` volume, so analyses survive restarts (`docker compose down -v` wipes them).
Override ports with `BACKEND_PORT` / `FRONTEND_PORT` in `.env`.

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `LLM_MODEL` | `unconfigured` | Fallback OpenRouter model slug; the UI selection normally overrides it |
| `LLM_BASE_URL` | `https://openrouter.ai/api/v1` | OpenAI-compatible endpoint (**must end in `/v1`**) |
| `OPENROUTER_API_KEY` | `unconfigured` | OpenRouter API key (required) |
| `CV_DB_PATH` | `./data/cvchecker.db` | SQLite database file |

Other settings (timeouts, analysis concurrency, TTL, posting-fetch limits) live in
`backend/src/main/resources/application.yml`.

The model picker is limited to a curated list in `backend/src/main/resources/application.yml`
(`cvchecker.openrouter.models`): Qwen4 35B A3B, Mistral Nemo, Gemma 4 26B A4B (TEE), Gemma 3 4B
and Llama 3.1 8B. Clear the list to expose OpenRouter's whole text-model catalog.

## Stack

| Layer | Technology |
|---|---|
| Frontend | Angular 22 (standalone, signals, zoneless), Tailwind CSS 4, Vitest |
| Backend | Java 21, Spring Boot 4.1, Spring MVC, virtual threads |
| LLM | Spring AI 2.0 → OpenRouter (OpenAI-compatible API) |
| Push | SSE (`SseEmitter`, one global stream) |
| PDF | Apache PDFBox 3 (extraction and rendering, embedded DejaVu Sans) |
| Data | SQLite (`sqlite-jdbc` + Spring JDBC) |

## Tests

```bash
# backend — live OpenRouter tests are skipped unless OPENROUTER_LIVE=1
cd backend
./mvnw test
OPENROUTER_LIVE=1 LLM_MODEL=<model-id> ./mvnw test

# frontend
cd frontend
npm run lint
npm run build
npx ng test --watch=false
```

## Project structure

```
backend/            Spring Boot API, analysis pipeline, LLM, PDF, SQLite
frontend/           Angular SPA (workspace: analyses, CV, model, skill gaps)
assets/screenshots/ Images used by this README
```
