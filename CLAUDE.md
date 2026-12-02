# Project: AI Multi-Agent Chaos & Resilience Simulator

## Strict Tech Stack Rules
- **Java Version:** Java 17 ONLY. Do NOT use Java 21 features (no Virtual Threads, no SequencedCollections). Use standard `ExecutorService`, `CompletableFuture`, and Java 17 `record` classes.
- **Backend:** Spring Boot 3.4+, Spring Web, Spring Data JPA, PostgreSQL, Spring Boot Actuator, Spring AI.
- **Frontend:** React (TypeScript) + Vite + Tailwind CSS.
- **Architecture:** Monorepo containing `/target-victim-service`, `/simulator-backend`, and `/simulator-frontend`.

## Learning & Quality Rules
1. Before writing code for each step, output a concise **Architecture & Learning Summary** explaining why you chose the patterns and annotations.
2. Add brief inline comments explaining complex Java 17 concurrency and Spring AI structured output mapping.
3. Ensure all ports, database URLs, and frontend API endpoints are configurable via environment variables for cloud deployment.
