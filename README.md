# CV Checker

A job-application assistant: upload your CV as a PDF, pick an LLM served by
[OpenRouter](https://openrouter.ai), and the app scores how well the CV matches a job posting, shows
the gaps, and suggests concrete changes. Once you approve the edits, it renders a new ATS-friendly
PDF. Analyses and skill gaps are stored in PostgreSQL; the CV and posting text are sent to the
selected OpenRouter model. Each account has its own CV, analyses, skill gaps and model selection.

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
- **Persistence** — analyses and skill gaps are stored in PostgreSQL (Amazon RDS on AWS).
- **Multi-user** — sign in with Amazon Cognito; every account has its own CV, analyses, skill gaps
  and model selection.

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
| PostgreSQL | 16+ (the compose `postgres` service provides one locally) |
| Docker + Compose | optional, for running everything in containers |

Maven is not required — the repo includes `./mvnw`. Set `OPENROUTER_API_KEY`; the model list comes
from `https://openrouter.ai/api/v1/models`.

## Run (dev)

### 1. Backend (`:8080`)

The backend needs PostgreSQL. The quickest local option is the compose service:

```bash
docker compose up -d postgres
```

If port 5432 is already taken, use another host port and point the backend at it:
`DB_PORT=5433 docker compose up -d postgres` and
`DB_URL=jdbc:postgresql://localhost:5433/cvchecker ./mvnw spring-boot:run`.

Then start the backend (defaults: `jdbc:postgresql://localhost:5432/cvchecker`, user/password
`cvchecker`):

```bash
cd backend
./mvnw spring-boot:run
```

The backend auto-loads the repo-root `.env` (`spring.config.import`), so `OPENROUTER_API_KEY`,
`LLM_MODEL` and the `DB_*` variables from `.env` are picked up without exporting them. If you do not
have one, `cp .env.example .env` (it sets `SECURITY_ENABLED=false` for local dev). You can still
override them inline:

```bash
OPENROUTER_API_KEY=<key> LLM_MODEL=<model-id> ./mvnw spring-boot:run
```

`<model-id>` is an OpenRouter model slug from the `GET /api/v1/models` response (e.g.
`openai/gpt-4o-mini`). You can also select a model later in the UI, in which case `LLM_MODEL` is not
required.

Auth is disabled in the dev build: set `SECURITY_ENABLED=false` in `.env` (or inline) so no Cognito
user pool is needed. The production default is `true`.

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
cp .env.example .env     # set OPENROUTER_API_KEY and (optionally) LLM_MODEL / DB_PASSWORD
docker compose up --build
```

Frontend: <http://localhost:4200>, backend: `http://localhost:8080`. PostgreSQL runs in the
`postgres` service and its data lives in the `postgres-data` volume, so analyses survive restarts
(`docker compose down -v` wipes them). Override ports with `BACKEND_PORT` / `FRONTEND_PORT` /
`DB_PORT` in `.env`. The compose backend defaults to `SECURITY_ENABLED=false`; set it to `true` and
fill the Cognito variables in `.env` for a real login.

## Deploying on AWS

The app is a standard Spring Boot container, so the database is the only stateful piece. The
recommended AWS database is **Amazon RDS for PostgreSQL** (managed backups, patching and Multi-AZ;
`db.t4g.micro` is enough for a small deployment). Create the instance in a private subnet, allow
port 5432 from the backend's security group, and set the initial database name to `cvchecker` and
the master username to `cvchecker` (or adjust `DB_URL`/`DB_USERNAME` to match). Then configure:

```bash
DB_URL=jdbc:postgresql://<rds-endpoint>:5432/cvchecker
DB_USERNAME=cvchecker
DB_PASSWORD=<strong-password>
```

The schema is created automatically on first start (`CREATE TABLE IF NOT EXISTS`). The multi-user
schema adds `user_id` to every table, so start from a fresh database (or drop the old tables) when
upgrading from the single-user version. If you expect variable traffic or want auto-scaling,
**Aurora PostgreSQL Serverless** is the drop-in alternative — the same JDBC driver and environment
variables work. DynamoDB is not a fit here because the persistence layer is SQL/JDBC.

For the login, create the Cognito user pool/app client described in **Authentication** and set
`SECURITY_ENABLED=true` plus the two Cognito variables on the backend; build the frontend with the
production environment file filled in.

## Authentication (Amazon Cognito)

The app uses a Cognito user pool with **managed login** and the **authorization code + PKCE** flow
(public SPA client, no client secret). The backend validates the access token as an OAuth2 resource
server; the user id is the token's `sub` claim, and every CV, analysis, skill gap, cluster and model
selection is scoped to it.

1. Create a user pool and a public app client (no secret) with managed login enabled. Add the
   callback and logout URLs exactly as the app uses them, e.g. `http://localhost:4200/` and
   `https://app.example.com/`. Enable the `openid`, `email`, `profile` and `offline_access` scopes.
2. Set the backend environment:

   ```bash
   SECURITY_ENABLED=true
   COGNITO_ISSUER_URI=https://cognito-idp.<region>.amazonaws.com/<userPoolId>
   COGNITO_CLIENT_ID=<appClientId>
   ```

3. Fill the same issuer/client id in `frontend/src/environments/environment.production.ts` (the
   production build replaces `environment.ts` with it). The dev/test build has auth disabled, so
   `npm run start` works without Cognito.
4. The SSE stream authenticates with `?access_token=…` because `EventSource` cannot send headers;
   the backend accepts that query parameter only for the token, and the token is short-lived.

Local dev and tests use `SECURITY_ENABLED=false` (`docker-compose.yml` defaults to it, `.env.example`
sets it, and the test `application.properties` sets it), which maps every request to the single
`dev-user`.

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `LLM_MODEL` | `unconfigured` | Fallback OpenRouter model slug; the UI selection normally overrides it |
| `LLM_BASE_URL` | `https://openrouter.ai/api/v1` | OpenAI-compatible endpoint (**must end in `/v1`**) |
| `OPENROUTER_API_KEY` | `unconfigured` | OpenRouter API key (required) |
| `DB_URL` | `jdbc:postgresql://localhost:5432/cvchecker` | PostgreSQL JDBC URL (RDS endpoint on AWS) |
| `DB_USERNAME` | `cvchecker` | Database user |
| `DB_PASSWORD` | `cvchecker` | Database password (set a real one on AWS) |
| `DB_POOL_SIZE` | `5` | HikariCP connection pool size |
| `SECURITY_ENABLED` | `true` | Validate Cognito JWTs; set `false` for local dev/tests |
| `COGNITO_ISSUER_URI` | — | `https://cognito-idp.<region>.amazonaws.com/<userPoolId>` |
| `COGNITO_CLIENT_ID` | — | Public app client id (no client secret) |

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
| Data | PostgreSQL 16 (Amazon RDS on AWS; `postgresql` JDBC + HikariCP) |
| Auth | Amazon Cognito (managed login, authorization code + PKCE) |
| Security | Spring Security OAuth2 Resource Server (Cognito JWT) |

## Tests

```bash
# backend — live OpenRouter tests are skipped unless OPENROUTER_LIVE=1;
# the persistence test starts a PostgreSQL Testcontainer (skipped without Docker)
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
backend/            Spring Boot API, analysis pipeline, LLM, PDF, PostgreSQL
frontend/           Angular SPA (workspace: analyses, CV, model, skill gaps)
assets/screenshots/ Images used by this README
```
