# FlashLedger Engineering Standards

Enforce these rules across all development in this repository.

## Tech Stack
- **Backend**: Java 21, Spring Boot 3.4+, Maven, Spring Data JPA, Spring Web, Spring Validation, Spring Kafka, Spring Data Redis, Flyway.
- **Database & Infra**: PostgreSQL 16 (Flyway SQL migrations in `backend/src/main/resources/db/migration`), Redis 7, Apache Kafka (KRaft mode), Nginx.
- **Frontend**: React 19, Vite, TypeScript, Tailwind CSS in `/frontend`.

## Financial & Concurrency Invariants
- Never use `double` or `float` for money; store all amounts in minor units (`BIGINT` / `Long` cents) alongside `currency` (`VARCHAR(3)`).
- Every `JournalEntry` must contain balanced `Posting` rows (`DEBIT` sum == `CREDIT` sum).
- Always sort account IDs ascending before acquiring row locks (`PESSIMISTIC_WRITE`) to prevent deadlocks.
- All mutating REST endpoints (`POST`, `PUT`, `PATCH`) must require and enforce an `Idempotency-Key` header.

## Git Commit Standard (Strictly Enforced)
- Before committing, check `git status` and `git diff --stat`.
- Write a single-line, lowercase, first-person human commit message under 65 characters with no trailing period.
- Write like a solo developer leaving a casual note for themselves (e.g., `i set up the spring boot + react monorepo and ledger tables`).
- Never use corporate/AI words ("comprehensive", "robust", "enhance", "streamline", "implementing") or list filenames.
- Stage all intended files, commit, and `git push origin main`.
