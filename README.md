# AI Multi-Agent Chaos & Resilience Simulator

**Point it at a Spring Boot microservice. An AI Attacker reads the service's OpenAPI spec and
designs hostile traffic, a concurrent load engine fires it, Actuator telemetry measures the
damage, and an AI Defender diagnoses the root cause and writes the code fix, streamed live to
an SRE dashboard.**

![Java 17](https://img.shields.io/badge/Java-17-orange)
![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F)
![Spring AI 1.0](https://img.shields.io/badge/Spring%20AI-1.0-6DB33F)
![React 19](https://img.shields.io/badge/React-19%20%2B%20TypeScript-61DAFB)
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-336791)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)

![Dashboard: a memory-stress run detecting thread saturation and heap growth](docs/dashboard.jpg)

*A real run against the bundled victim service: 50 concurrent threads. The Defender spots
thread saturation (p95 2.6 s) and +20 MB heap growth, and proposes Resilience4j and Caffeine
patches.*

---

## Why this project

Chaos engineering usually needs hand-written attack scripts and a human to read the
dashboards afterwards. This simulator automates both ends of that loop:

1. **Discover** the attack surface from the target's OpenAPI document, with no configuration per endpoint.
2. **Attack** with LLM-designed payloads (edge cases, memory pressure, traffic bursts).
3. **Measure** status codes, latency percentiles and JVM heap growth via Spring Boot Actuator.
4. **Diagnose & fix**: a "Principal SRE" agent returns a typed verdict with a unified-diff patch.

It ships with a deliberately fragile **target-victim-service** with three real production
bugs to find: an unbounded in-memory cache, a blocking downstream call with no timeout, and
a `NullPointerException` on missing input.

## Architecture

```
                          ┌─────────────────────────────────────────────┐
                          │   simulator-frontend  (React + TS + Vite)   │
                          │   nginx · Tailwind dark SRE dashboard       │
                          │                                             │
                          │  [Config] ──► [Live Battle] ──► [Defender]  │
                          └──────┬──────────────────────▲───────────────┘
             POST /api/chaos/run │                      │ GET /api/chaos/stream/{runId}
             (202 + runId)       │                      │ text/event-stream (SSE)
                                 ▼                      │
┌────────────────────────────────────────────────────────┴──────────────────────────────┐
│                       simulator-backend  (Java 17 · Spring Boot 3.5)                   │
│                                                                                        │
│  ChaosOrchestratorService  ── runs on a bounded "chaos-run-N" worker pool ──           │
│                                                                                        │
│   ① OpenApiParserService ──► ② Attacker Agent ──► ③ ChaosLoadRunnerService            │
│      swagger-parser            Spring AI             FixedThreadPool +                 │
│      ($ref fully inlined)      ChatClient →          CompletableFuture burst           │
│                                List<AttackPayload>       │                             │
│                                                          ▼                             │
│   ⑤ Persist + STEP_COMPLETED ◄── ④ Defender Agent ◄── TelemetryCollectorService        │
│      PostgreSQL (JPA)              Spring AI             Actuator before/after          │
│                                    → DefenseDiagnosis    heap delta + health            │
│                                                                                        │
│  RunEventBroker: SseEmitter fan-out, replay for late subscribers                       │
└───────────┬───────────────────────────────────────┬────────────────────┬───────────────┘
            │ JDBC                                  │ attack traffic     │ telemetry
            ▼                                       ▼ :8081              ▼ :9081/actuator
   ┌─────────────────┐          ┌──────────────────────────────────────────────────────┐
   │  PostgreSQL 16  │          │  target-victim-service  (Spring Boot, intentionally  │
   │  target_service │          │  flawed)  POST /api/orders · GET /api/orders/{id}    │
   │  chaos_run      │          │  • unbounded ConcurrentHashMap cache → heap growth   │
   │  defense_report │          │  • Thread.sleep(400) "payment call" → thread         │
   └─────────────────┘          │    saturation   • null orderId → HTTP 500 (NPE)      │
                                └──────────────────────────────────────────────────────┘
          OpenAI (optional) ◄── Attacker & Defender agents; rule-based fallback without a key
```

**One run, step by step** (each step is pushed to the browser as an SSE event):

| Event | What happens |
|---|---|
| `STEP_PARSING_OPENAPI` | Fetch and fully resolve the target's OpenAPI 3.0/3.1 document into endpoint + JSON-schema pairs |
| `STEP_ATTACKER_GENERATING` | Attacker agent turns schemas + focus mode into 10 typed `AttackPayload`s |
| `STEP_EXECUTING_SPIKE` | Heap/health snapshot → concurrent burst (10–50 threads, 100 requests) → second snapshot |
| `STEP_DEFENDER_ANALYZING` | Defender agent receives status breakdown, error samples, p50/p95/peak latency and heap delta |
| `STEP_COMPLETED` / `STEP_FAILED` | Run + `DefenseReport` persisted; final payload streamed to the dashboard |

## Engineering highlights

### Java 17 concurrency, without virtual threads
- **Load engine**: [`ChaosLoadRunnerService`](simulator-backend/src/main/java/com/chaos/simulator/load/ChaosLoadRunnerService.java)
  fans requests out with `Executors.newFixedThreadPool(n)` + `CompletableFuture.supplyAsync`,
  joins them with `allOf(...).orTimeout(...)` as a hard deadline for the whole burst, and keeps
  partial results with `getNow(...)`. Latency is measured with `System.nanoTime()`; p50/p95
  use nearest-rank percentiles. A shared `java.net.http.HttpClient` is pinned to HTTP/1.1 so
  concurrency means concurrent connections, the way real traffic arrives.
- **Back-pressure**: runs execute on a bounded `ThreadPoolTaskExecutor`
  ([`AsyncConfig`](simulator-backend/src/main/java/com/chaos/simulator/config/AsyncConfig.java)).
  When its queue is full, `TaskRejectedException` becomes **HTTP 429** instead of unbounded attack runs.
- **Event fan-out**: [`RunEventBroker`](simulator-backend/src/main/java/com/chaos/simulator/events/RunEventBroker.java)
  appends to the history and delivers live events under one monitor, so a subscriber joining
  mid-run gets every event **exactly once and in order**. It uses `CopyOnWriteArrayList` for
  emitters and a `ScheduledExecutorService` to evict finished runs.

### Dynamic OpenAPI parsing
[`OpenApiParserService`](simulator-backend/src/main/java/com/chaos/simulator/openapi/OpenApiParserService.java)
uses swagger-parser with `resolveFully`, so every `$ref` is inlined and each endpoint comes
with a self-contained JSON schema the LLM can read. It handles both **OpenAPI 3.0 and 3.1**
(3.1 needs the `Json31` mapper for type arrays such as `["string","null"]`). The fetch uses
explicit connect/read timeouts, so a hanging target can't stall the simulator.

### Spring AI structured outputs
Both agents use `ChatClient` with **typed responses** instead of parsing free text:

```java
// Attacker: JSON Schema derived from the record, model reply mapped back by Jackson
List<AttackPayload> payloads = chatClient.prompt()
        .user(u -> u.text(USER_PROMPT)
                .param("focus", focusMode.name())
                .param("endpoints", describe(endpoints)))
        .call()
        .entity(new ParameterizedTypeReference<List<AttackPayload>>() {});

// Defender
DefenseDiagnosis diagnosis = chatClient.prompt()
        .user(u -> u.text(USER_PROMPT).param("evidence", toJson(input)))
        .call()
        .entity(DefenseDiagnosis.class);   // record(rootCauseSummary, severity, suggestedPatchDiff)
```

Model output is still treated as untrusted: payloads aimed at endpoints that aren't in the
spec are dropped, HTTP methods are normalized, and an unknown severity falls back to a
computed one. Without `SPRING_AI_OPENAI_API_KEY`, or if the call fails, **rule-based fallbacks**
([`HeuristicPayloadGenerator`](simulator-backend/src/main/java/com/chaos/simulator/attack/HeuristicPayloadGenerator.java),
[`HeuristicDefender`](simulator-backend/src/main/java/com/chaos/simulator/defense/HeuristicDefender.java))
produce the same types. The whole demo runs offline and the tests are deterministic.

### Actuator telemetry
[`TelemetryCollectorService`](simulator-backend/src/main/java/com/chaos/simulator/telemetry/TelemetryCollectorService.java)
reads `/actuator/metrics/jvm.memory.used?tag=area:heap` (Micrometer sums Eden + Survivor +
Old Gen) and `/actuator/health` before and after each burst. In Docker the victim serves
Actuator on a **separate management port and thread pool** (`MANAGEMENT_PORT=9081`), so
observability survives the very thread saturation being tested.

### Real-time UI over plain HTTP
`SseEmitter` holds one async servlet response open and the React hook consumes it with the
browser's `EventSource`
([`useChaosRun.ts`](simulator-frontend/src/hooks/useChaosRun.ts)):
- **named-event listeners**: `onmessage` never fires for named events;
- **de-duplication by sequence id**, which survives reconnect replays;
- **closing on the terminal event**, which stops the browser's auto-reconnect.

Credentials typed into the dashboard are used **only** on attack traffic. They are never
persisted, logged, streamed, or shown to the LLM. An integration test asserts that the header
reaches the target but never appears in the event stream.

### Production packaging
- **Multi-stage Dockerfiles**: Maven builds on `eclipse-temurin:17-jdk`, and the app runs on
  `17-jre-alpine` as a non-root user with `MaxRAMPercentage` heap sizing and Actuator healthchecks.
- **One frontend image for every environment**: the nginx entrypoint writes
  `VITE_API_BASE_URL` into `/config.js` when the container starts.
- **Cloud-ready ports**: every service honours the `$PORT` that Railway and Render inject.

## Quick start (Docker Compose)

Requirements: Docker Desktop (or Docker Engine + Compose v2).

```bash
git clone https://github.com/yvmsai/ai-chaos-resilience-simulator.git
cd ai-chaos-resilience-simulator
cp .env.example .env          # optional: add SPRING_AI_OPENAI_API_KEY, change ports
docker compose up --build
```

| Service | URL |
|---|---|
| Dashboard | http://localhost:3000 |
| Simulator API | http://localhost:8080 |
| Victim Swagger UI | http://localhost:8081/swagger-ui.html |

Then in the dashboard:
1. Click **Load Demo Victim Service**.
2. Pick **50 threads** and **Memory stress** (or **Edge-case payloads**).
3. Click **Launch AI Chaos Simulation** and watch the steps stream in.

> **Port already in use?** Override in `.env`: `BACKEND_PORT=8090` together with
> `VITE_API_BASE_URL=http://localhost:8090`, or `POSTGRES_PORT=5433`.
>
> **Apple Silicon:** `eclipse-temurin:17-jre-alpine` is published for `linux/amd64` only, so
> Compose runs the two Java containers under Docker Desktop's emulation (the Maven build
> stage still runs natively). It works out of the box; startup is just slower.

Stop with `docker compose down`, or `docker compose down -v` to also wipe the database.

### Configuration

| Variable | Default | Used by | Purpose |
|---|---|---|---|
| `SPRING_AI_OPENAI_API_KEY` | *(empty → heuristic agents)* | backend | Enables the LLM Attacker/Defender |
| `AI_MODEL` | `gpt-4o-mini` | backend | OpenAI chat model |
| `DEMO_VICTIM_URL` | `http://target-victim-service:8081` | backend | Target behind **Load Demo Victim Service** |
| `DEMO_VICTIM_ACTUATOR_URL` | `http://target-victim-service:9081/actuator` | backend | Telemetry endpoint for the demo target |
| `VITE_API_BASE_URL` | `http://localhost:8080` | frontend | Backend URL **as seen by the browser** (runtime) |
| `ALLOWED_ORIGINS` | `*` | backend | CORS origins; set to the frontend URL in production |
| `SPRING_DATASOURCE_URL` or `DB_HOST`/`DB_PORT`/`DB_NAME` | compose Postgres | backend | Database location |
| `CHAOS_RUN_WORKERS` / `CHAOS_RUN_QUEUE` | `2` / `20` | backend | Concurrent runs / queued runs before 429 |
| `LOAD_MAX_CONCURRENCY` / `LOAD_MAX_TOTAL_REQUESTS` | `200` / `1000` | backend | Safety caps on a single burst |

`.env.example` documents the rest (ports, Postgres credentials, victim thread pool).

## Deploy to the cloud

The Java services build from their Dockerfiles and listen on the platform's `$PORT`.
The Docker frontend picks up the backend URL at container start (Railway). On Render the
frontend is a static site that reads it at build time.

### Render + Neon (free tier, recommended)
PostgreSQL runs on **[Neon](https://neon.tech)** (its free database doesn't expire). The
three services run on **Render**, defined in [`render.yaml`](render.yaml):

| Piece | Hosted as | Free-tier behaviour |
|---|---|---|
| PostgreSQL | Neon free project | Scales to zero when idle, wakes on the next query |
| `chaos-backend` | Render web service (Docker) | Sleeps after 15 min idle |
| `chaos-victim` | Render web service (Docker) | Sleeps after 15 min idle |
| `chaos-frontend` | Render **Static Site** | Never sleeps, uses no instance hours |

**1. Create the database on Neon**
1. Create a project in the Neon console. The default database `neondb` and role `neondb_owner` are fine.
2. Under **Connect**, turn **Connection pooling off** to get the *direct* host (without `-pooler`).
   Neon shows a string like `postgresql://neondb_owner:<password>@ep-xxx.us-east-2.aws.neon.tech/neondb?sslmode=require`.
3. JDBC needs that split into three values. Keep `sslmode=require`; you can drop any other query parameters:
   ```
   SPRING_DATASOURCE_URL=jdbc:postgresql://ep-xxx.us-east-2.aws.neon.tech/neondb?sslmode=require
   SPRING_DATASOURCE_USERNAME=neondb_owner
   SPRING_DATASOURCE_PASSWORD=<password>
   ```
   Hibernate creates the tables on the backend's first start.

**2. Deploy on Render**
1. In Render, choose **New → Blueprint** and select this repository.
2. Fill in the values Render prompts for. Service URLs follow `https://<name>.onrender.com`:

   | Service | Variable | Value |
   |---|---|---|
   | chaos-backend | `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | from Neon (above) |
   | chaos-backend | `DEMO_VICTIM_URL` | `https://chaos-victim.onrender.com` |
   | chaos-backend | `ALLOWED_ORIGINS` | `https://chaos-frontend.onrender.com` |
   | chaos-backend | `SPRING_AI_OPENAI_API_KEY` | your key, or leave empty for heuristic agents |
   | chaos-frontend | `VITE_API_BASE_URL` | `https://chaos-backend.onrender.com` |
3. **Apply**, wait for the three deploys, then open `https://chaos-frontend.onrender.com`.

If Render gives a service a different hostname (for example because the name was taken),
update the URL variables to match. The frontend inlines `VITE_API_BASE_URL` at build time,
so **redeploy the static site** after changing it.

**Already set in the Blueprint for the free tier**
- **Neon-friendly connection pool:** at most 5 connections, and idle ones close after 60 s
  (`SPRING_DATASOURCE_HIKARI_*`), so Neon can scale to zero. Hikari validates connections
  before use, so the backend reconnects cleanly after Neon wakes.
- **Cold-start tolerance:** `OPENAPI_READ_TIMEOUT=120s`. A sleeping victim takes about a
  minute to wake; without this, a run would fail at `STEP_PARSING_OPENAPI`.
- **512 MB instances:** `JAVA_OPTS` caps the heap at 70% of the container's memory.

**Before a demo:** open the backend and victim URLs (`/actuator/health`) once to wake them.
Render's 750 free instance-hours a month are shared by all your services. Sleeping services
don't use them, so a portfolio demo fits easily.

### Railway
Each service directory contains a [`railway.toml`](simulator-backend/railway.toml) (Dockerfile build + healthcheck).

1. **New Project → Deploy from GitHub repo**, then add the same repo twice more, so there are
   three services named `target-victim-service`, `simulator-backend` and `simulator-frontend`.
2. For each service, under **Settings**:
   - set **Root Directory** to `/<service-dir>`;
   - set **Config File Path** to `/<service-dir>/railway.toml`;
   - under **Networking**, click **Generate Domain**.
3. **New → Database → PostgreSQL**.
4. Set the variables. Railway resolves `${{…}}` references between services:

   **simulator-backend**
   ```
   DB_HOST=${{Postgres.PGHOST}}
   DB_PORT=${{Postgres.PGPORT}}
   DB_NAME=${{Postgres.PGDATABASE}}
   SPRING_DATASOURCE_USERNAME=${{Postgres.PGUSER}}
   SPRING_DATASOURCE_PASSWORD=${{Postgres.PGPASSWORD}}
   DEMO_VICTIM_URL=https://${{target-victim-service.RAILWAY_PUBLIC_DOMAIN}}
   ALLOWED_ORIGINS=https://${{simulator-frontend.RAILWAY_PUBLIC_DOMAIN}}
   SPRING_AI_OPENAI_API_KEY=sk-...        # optional
   ```
   **simulator-frontend**
   ```
   VITE_API_BASE_URL=https://${{simulator-backend.RAILWAY_PUBLIC_DOMAIN}}
   ```
   **target-victim-service**: `TOMCAT_MAX_THREADS=20` (optional; makes saturation easy to see).
5. Deploy, then open the frontend's domain.

> ⚠️ The victim service is **intentionally vulnerable**, and the simulator generates real load.
> Only point it at services you own and are allowed to stress-test.

## Local development (without Docker for the apps)

Requires JDK 17+ and Node 20.19+.

```bash
docker compose up -d postgres                                  # database only
cd target-victim-service && ./mvnw spring-boot:run              # :8081
cd simulator-backend     && ./mvnw spring-boot:run              # :8080
cd simulator-frontend    && npm install && npm run dev          # :5173
```

Tests: `./mvnw verify` in each Java module (simulator-backend: 40 tests, covering the full
async pipeline against an in-process fake victim, the SSE replay, and Defender structured
output with a stubbed model). Use `npm run build` for the frontend type-check and build.

## API

| Method & path | Description |
|---|---|
| `GET /api/services/demo-preset` | URLs of the bundled victim |
| `POST /api/services` · `GET /api/services` | Register / list target services |
| `GET /api/services/{id}/endpoints` | Parsed OpenAPI endpoints with resolved schemas |
| `POST /api/chaos/run` | `{serviceId, focusMode, concurrencyLevel, totalRequests?, authHeader?}` → **202** `{runId, streamUrl}` |
| `GET /api/chaos/stream/{runId}` | `text/event-stream` of `STEP_*` events (late subscribers get a replay) |
| `GET /api/chaos/runs/{runId}` | Stored run + Defender report |
| `GET /api/chaos-runs?targetServiceId=` | Run history |

Errors use RFC 7807 `application/problem+json` (400 validation, 404, 429 queue full, 502 bad target spec).

## Project structure

```
├── target-victim-service/   Spring Boot service with planted resilience bugs (the target)
├── simulator-backend/       Orchestrator, AI agents, load engine, telemetry, SSE, JPA
│   └── src/main/java/com/chaos/simulator/
│       ├── openapi/    spec discovery            ├── attack/     Attacker agent + heuristics
│       ├── load/       concurrent burst engine   ├── telemetry/  Actuator snapshots
│       ├── defense/    Defender agent            ├── events/     SSE broker
│       ├── chaos/      orchestrator + API        └── registry/, run/, domain/, repository/
├── simulator-frontend/      React + TypeScript + Tailwind dashboard (nginx in Docker)
├── docker-compose.yml       Postgres + all three services
├── render.yaml              Render Blueprint (database on Neon)
└── .env.example             Documented configuration
```

## Tech stack

**Backend:** Java 17, Spring Boot 3.5 (Web, Data JPA, Validation, Actuator), Spring AI 1.0
(OpenAI), swagger-parser 2.1, PostgreSQL 16, Lombok, JUnit 5 + MockMvc + H2.
**Frontend:** React 19, TypeScript, Vite, Tailwind CSS v4, native `EventSource`.
**Ops:** Docker multi-stage builds, nginx, Docker Compose, Render Blueprint, Railway.

## Roadmap

- Flyway migrations (replacing `ddl-auto=update`)
- Authentication and per-user target ownership
- Re-run the attack against the patched service to verify that the fix holds
- Run history and comparison view in the dashboard
