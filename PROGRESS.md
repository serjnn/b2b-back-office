# Implementation Progress — B2B Corporate Banking Operations Platform

## Phase 0: Project Skeleton, Shared Common Module & Infrastructure
- [x] Initialize Git repository and `.gitignore`
- [x] Initialize multi-module Maven build (`pom.xml`, `mvnw`, Java 17, Spring Boot 3.3.4, Spring Cloud 2023.0.3)
- [x] Implement `common-lib` (`ApiErrorResponse`, `CursorPageResponse`, `CursorCodec`, `HmacPartitionKeyGenerator`, `PiiMaskingConverter`, Kafka event `record` contracts)
- [x] Add unit tests for `common-lib` (HMAC, Base64 cursor codec, PII masking, JSON serialization of events)
- [x] Add `docker-compose.yml` and `docker/postgres/init-schemas.sql` (PostgreSQL 16, MongoDB 7, Redis 7, Kafka KRaft + topic init, MinIO + bucket init)
- [x] Phase 0 Gate: `docker compose up -d` starts infrastructure cleanly & `./mvnw test` passes
  - *Notes:* Used `pgsty/minio:latest` and `pgsty/mc:latest` because official Docker Hub `minio/*` repositories were removed. Added `ALTER DEFAULT PRIVILEGES FOR ROLE profile_user` / `deals_user` so `reporting_user` gets `SELECT` on Liquibase-created tables. Host Postgres port is configurable via `${POSTGRES_HOST_PORT:-5432}` (`5433` used locally because local PostgreSQL 17 occupies `5432`).

## Phase 1: `external-mocks-service` (Port 8085)
- [x] Scaffold `external-mocks-service` with Spring Web, Kafka, Actuator, Logback PII masking
- [x] Implement mock controllers (MDM, FNS, SPARK, BKI, Anti-Fraud with delay/error headers, CryptoPro EDS)
- [x] Implement ABS Kafka consumer on `corp.deals.closed` and `GET /mock/abs/received-deals`
- [x] Add unit/WebMvc tests and `Dockerfile`
- [x] Phase 1 Gate: Tests pass, container starts in `docker compose`, `/actuator/health` returns `UP`
  - *Notes:* Verified WebMvc + EmbeddedKafka tests (5/5 passed), live endpoints on `:8085`, Kafka partition assignment on `corp.deals.closed-0..5`, and Logback PII redaction (`inn=7707******`).

## Phase 2: `client-profile-service` (Port 8081)
- [x] Liquibase migrations (`client_profile` schema) and JPA entities (`Holding`, `Client`, `LegalEntity`, `IndividualEntrepreneur`, `ManagerAssignment`)
- [x] Polymorphic `ClientCreateRequest`, Jakarta Validation, RBAC headers (`X-User-Role`, `X-User-Tab`) & IDOR protection
- [x] Redis cache-aside (`client:card:{inn}`, TTL 20m), Feign fallback to MDM outside `@Transactional`, cursor pagination
- [x] Unit tests + Testcontainers (PostgreSQL + Redis + WireMock) + N+1 query count verification + `Dockerfile`
- [x] Phase 2 Gate: Tests pass, container starts in `docker compose`, `/actuator/health` returns `UP`
  - *Notes:* Verified keyset cursor pagination without `OFFSET` (<= 2 SQL statements per page via Hibernate `Statistics`), IDOR blocking even on Redis cache hit, live MDM fallback against `external-mocks-service`, and `reporting_user` SELECT grant.

## Phase 3: `deal-application-service` (Port 8082)
- [x] Liquibase migrations (`deals` schema) and JPA entities (`Deal`, `DealStatusHistory`, `OutboxEvent`)
- [x] Finite State Machine, optimistic locking (`@Version` -> `409 Conflict`), Transactional Outbox poller (`FOR UPDATE SKIP LOCKED`)
- [x] Kafka consumers (`DossierReadyEvent`, `DossierInvalidatedEvent` compensation rollback, `VerificationCompletedEvent` with `verificationCycleId` check)
- [x] Unit tests + Testcontainers (PostgreSQL + Kafka) + `Dockerfile`
- [x] Phase 3 Gate: Tests pass, container starts in `docker compose`, `/actuator/health` returns `UP`
  - *Notes:* Outbox relay splits short `FOR UPDATE SKIP LOCKED` claims from Kafka `.get()` calls outside `@Transactional` with consecutive-failure load shedding. Verified `reporting_user` SELECT grant on `deals.deals` and `deals.deal_status_history`.

## Phase 4: `document-vault-service` (Port 8083)
- [x] MongoDB `Dossier` document & unique `dealId` index, checklist rules `@ConfigurationProperties` record
- [x] MinIO S3 upload, SHA-256 checksum, CryptoPro Feign verification (outside DB/Kafka transactions), `DossierReadyEvent`
- [x] Idempotent `DealCreatedEvent` consumer and `DELETE` revocation flow (`REVOKED`, increment `verificationCycleId`, `DossierInvalidatedEvent`)
- [x] Unit tests + Testcontainers (MongoDB + MinIO + Kafka + WireMock) + `Dockerfile`
- [x] Phase 4 Gate: Tests pass, container starts in `docker compose`, `/actuator/health` returns `UP`
  - *Notes:* Bracketed YAML checklist keys (`[LEGAL_ENTITY:CREDIT_LINE]`, etc.) in `application.yml` so Spring Boot preserves `:` and `_` verbatim; `Dossier` retains all MinIO objects on `DELETE` revocation and only increments `verificationCycleId` when an active `VALIDATED` version is revoked; verified 4/4 `document-vault-service` tests (`MongoDBContainer`, `KafkaContainer`, `pgsty/minio`, WireMock) and live `/actuator/health` = `UP`.

## Phase 5: `integration-gateway-service` (Port 8084)
- [x] Liquibase migrations (`audit` schema) and `VerificationAudit` JPA entity
- [x] `DossierReadyEvent` manual-ack consumer + Redis idempotency (`SETNX idemp:verify:{eventId}`, TTL 72h)
- [x] Parallel bounded `ExecutorService` calls to FNS, SPARK, BKI, Anti-Fraud with Redis caching (`ext:cache:{source}:{innHash}`, TTL 24h)
- [x] Resilience4j (`CircuitBreaker`, `TimeLimiter`, `Bulkhead`) fallbacks (`DEGRADED_FALLBACK`) and verdict aggregation
- [x] Unit tests + Testcontainers (PostgreSQL + Redis + Kafka + WireMock) + `Dockerfile`
- [x] Phase 5 Gate: Tests pass, container starts in `docker compose`, `/actuator/health` returns `UP`
  - *Notes:* Kept `@CircuitBreaker(fallbackMethod=...)` outermost around `@TimeLimiter` and `@Bulkhead` so timeouts record circuit failures and never cache `DEGRADED_FALLBACK` in Redis; consumer ignores and acks `DossierInvalidatedEvent` safely and releases idempotency lock on transient errors for DLT retry; verified 5/5 tests and live `/actuator/health` = `UP`.

## Phase 6: `reporting-export-service` (Port 8086)
- [x] Read-only HikariCP pool (`reporting_user`, `maximum-pool-size=10`, `read-only=true`) + streaming JDBC `fetchSize=500`
- [x] Streaming `SXSSFWorkbook(100)` Excel export (`GET /api/v1/reports/deals/export`) with `dispose()` in `finally` & export audit log
- [x] Funnel SLA analytics endpoint (`GET /api/v1/reports/funnel`)
- [x] 5,000-row Testcontainers PostgreSQL integration test parsing `.xlsx` + `Dockerfile`
- [x] Phase 6 Gate: Tests pass, container starts in `docker compose`, `/actuator/health` returns `UP`
  - *Notes:* `@Transactional(readOnly = true)` ensures PostgreSQL `autoCommit=false` for server-side cursor streaming (`fetchSize=500`); `SXSSFWorkbook(100)` streams rows directly from `ResultSet` with `dispose()`/`close()` in `finally`; verified 5,000-row `.xlsx` generation/parsing as `reporting_user` and live `/actuator/health` = `UP`.

## Phase 7: Full System Integration & End-to-End Verification
- [x] Build all 6 Docker images and start full stack via `docker compose up -d --build`
- [x] Run automated E2E verification script covering Scenarios A, B, and C
- [x] Finalize `README.md` with architecture summary and `curl` walkthroughs
- [x] Final verification & Git commit
  - *Notes:* Verified all 11 containers healthy in Docker Compose (`corp-postgres`, `corp-mongo`, `corp-redis`, `corp-kafka`, `corp-minio`, plus all 6 Spring Boot microservices on ports `8081`-`8086`), `e2e-verify.sh` Scenarios A, B, C + Excel/Funnel reporting passing end-to-end, and full `./mvnw test -B` reactor pass.

## Refactoring Phase 1 (P0 Security, Financial Integrity & Crash Fixes — Branch `refactor/fintech-hardening`)
- [x] `common-lib` & `external-mocks-service`: Shared `CorpBankPrincipal`, `CorpBankJwtAuthenticationConverter`, `CorpBankJwtSupport`, `LocalMockHeaderAuthenticationFilter` (strictly `@Profile("local-mock-auth")` / explicit non-prod flag), `CorpBankHttpSecurityConfigurer`; Russian INN/OGRN/OGRNIP mod-11/mod-13 checksum validators (`@ValidInn`, `@ValidOgrn`) and `@ValidCurrency`; checksum-valid MDM OGRN/OGRNIP responses.
- [x] `client-profile-service`: Pessimistic-locked atomic `assignManager` (`clearAutomatically=true` + full subclass reload + `Hibernate.unproxy`), SQLState `23505` duplicate-INN narrowing, checksum/length DTO validation, holdings RBAC, and fail-closed JWT + Actuator security.
- [x] `integration-gateway-service`: `ANTIFRAUD` cache bypass and risk-tiered FNS/high-value TTL controls (`F-01`), manager IDOR check on `/api/v1/verifications/audit/**`, internal S2S Bearer JWT propagation, and JWT + Actuator security.
- [x] `deal-application-service`: `POST /api/v1/deals` `Idempotency-Key` persistence (`002-deals-idempotency.sql`), strict operator vs system FSM transition separation, 4-eyes underwriting enforcement, `expectedVersion` `@NotNull`, amount/currency validation, `422` client lookup mapping, S2S JWT propagation, and JWT + Actuator security.
- [x] `document-vault-service`: Dossier `managerTabNumber` + `dealStatus` sync (`DealStatusChangedEvent`, `DealClosedEvent`), IDOR ownership checks, `docType` whitelist & `%PDF-` magic-byte guards, TOCTOU required-slot replacement `verificationCycleId` bump + invalidation/readiness emission, revoked download `409` block, and JWT + Actuator security.
- [x] `reporting-export-service` & Infrastructure: Manager IDOR scoping on `/deals/export` and `/funnel`, `ADMIN`/`AUDITOR` RBAC on `/audit`, Actuator `when_authorized` & probes hardening, `docker-compose.yml` `local-mock-auth` + S2S secret wiring, and checksum/`Idempotency-Key` updates in `e2e-verify.sh`.
