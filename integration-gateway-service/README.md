# Integration Gateway Service

Orchestrates automated parallel KYB/KYC and credit/risk verification across external systems (FNS, SPARK, BKI, Anti-Fraud) with Redis idempotency & selective caching, Resilience4j fault tolerance, PostgreSQL audit persistence, and manual-ack Kafka processing for the B2B Corporate Banking Operations Platform (`corpbank`). Runs on port **`8084`**.

---

## Table of Contents

- [Responsibilities & Architecture](#responsibilities--architecture)
- [Tech Stack & Dependencies](#tech-stack--dependencies)
- [Configuration, Resilience4j & Environment Variables](#configuration-resilience4j--environment-variables)
- [Security, RBAC & IDOR](#security-rbac--idor)
- [Database Schema (PostgreSQL + Liquibase)](#database-schema-postgresql--liquibase)
- [Kafka Integration & DLT](#kafka-integration--dlt)
- [Parallel Verification, Caching & Fallbacks](#parallel-verification-caching--fallbacks)
- [REST API Reference](#rest-api-reference)
- [Error Handling](#error-handling)
- [Logging & PII Masking](#logging--pii-masking)
- [Build, Run & Docker](#build-run--docker)
- [Test Suite](#test-suite)

---

## Responsibilities & Architecture

- **Event-Driven Orchestration:** Consumes `DossierReadyEvent` from `corp.documents.events` using manual immediate acknowledgment (`manual_immediate`) and publishes aggregated `VerificationCompletedEvent` results to `corp.verification.results`.
- **Redis SETNX Idempotency:** Prevents duplicate verification runs for the same `eventId` via `idemp:verify:<eventId>` (TTL `72h`), releasing the lock only on processing exceptions so retries/DLT can recover.
- **Parallel Bounded Execution & Resilience4j:** Executes FNS, SPARK, BKI, and Anti-Fraud checks concurrently on a bounded `ThreadPoolExecutor` (`externalVerificationExecutor`), wrapping each call in `@CircuitBreaker` (outermost) + `@TimeLimiter` + `@Bulkhead`. Failures/timeouts degrade cleanly to `DEGRADED_FALLBACK` -> `MANUAL_REVIEW`.
- **Selective Caching:** Caches FNS (`15m`) and SPARK/BKI (`24h`) in Redis (`ext:cache:<SOURCE>:<innHash>`), while **never** caching `ANTIFRAUD`, `DEGRADED_FALLBACK` results, or deals with `requestedAmount > 100,000,000`.
- **Audit Trail:** Persists one immutable `VerificationAudit` row per external check in PostgreSQL schema `audit` outside external HTTP I/O transactions.

```mermaid
flowchart LR
  K1[(Kafka: corp.documents.events)] -->|"DossierReadyEvent\n(manual_immediate ack)"| DC[DossierEventsKafkaConsumer]
  DC --> VO[VerificationOrchestratorService]
  VO -->|"1. SETNX idemp:verify:{eventId}\n(72h)"| R[(Redis 7.4)]
  VO -->|"2. Lookup client & deal\n(S2S JWT)"| CP[client-profile :8081\ndeal-application :8082]
  VO -->|"3. Parallel bounded pool\n+ Resilience4j"| EXT[External Mocks :8085\nFNS / SPARK / BKI / AntiFraud]
  R <-->|"ext:cache:{FNS,SPARK,BKI}:{innHash}"| VO
  VO -->|"4. Save 4 audit rows"| PG[(PostgreSQL:\naudit.verification_audit)]
  VO -->|"5. VerificationCompletedEvent"| K2[(Kafka: corp.verification.results)]
```

---

## Tech Stack & Dependencies

- **Maven coordinates:** `com.corpbank:integration-gateway-service:1.0.0-SNAPSHOT` (parent: `com.corpbank:b2b-office-platform:1.0.0-SNAPSHOT`, Spring Boot `3.3.4`, Java `17`)
- **Entry point:** `com.corpbank.integration.IntegrationGatewayApplication` (`@SpringBootApplication`, `@EnableFeignClients`, `@ConfigurationPropertiesScan`)
- **Dependencies (`integration-gateway-service/pom.xml`):**
  - `com.corpbank:common-lib`
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-aop`
  - `org.springframework.boot:spring-boot-starter-data-jpa`
  - `org.springframework.boot:spring-boot-starter-data-redis`
  - `org.springframework.boot:spring-boot-starter-security`
  - `org.springframework.boot:spring-boot-starter-oauth2-resource-server`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `org.springframework.boot:spring-boot-starter-actuator`
  - `org.springframework.cloud:spring-cloud-starter-openfeign`
  - `org.springframework.kafka:spring-kafka`
  - `io.github.resilience4j:resilience4j-spring-boot3` (`2.2.0`)
  - `org.liquibase:liquibase-core`
  - `org.postgresql:postgresql` (`runtime`)
  - Test scope: `spring-boot-starter-test`, `spring-security-test`, `spring-kafka-test`, `testcontainers` (`junit-jupiter`, `postgresql`, `kafka`), `spring-cloud-contract-wiremock`

---

## Configuration, Resilience4j & Environment Variables

Configured in [`src/main/resources/application.yml`](src/main/resources/application.yml) and bound to `IntegrationProperties` (`@ConfigurationProperties(prefix = "corp.verification")`):

| Property | Env Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `server.port` | — | `8084` | HTTP server port |
| `spring.datasource.url` | `DB_URL` | `jdbc:postgresql://localhost:5432/corp_bank?currentSchema=audit` | PostgreSQL JDBC URL (`audit` schema) |
| `spring.datasource.username` | `DB_USERNAME` | `audit_user` | DB username |
| `spring.datasource.password` | `DB_PASSWORD` | `Aud1t_Usr2026!` | DB password |
| `spring.datasource.hikari.maximum-pool-size` | — | `15` | HikariCP max pool size |
| `spring.data.redis.host` | `REDIS_HOST` | `localhost` | Redis host |
| `spring.data.redis.port` | `REDIS_PORT` | `6379` | Redis port |
| `spring.data.redis.password` | `REDIS_PASSWORD` | `R3d1s_C@che2026!` | Redis password |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `spring.kafka.consumer.group-id` | — | `integration-gateway-service` | Consumer group |
| `spring.kafka.listener.ack-mode` | — | `manual_immediate` | Manual immediate acknowledgment (`enable-auto-commit: false`) |
| `corp.verification.external-mocks-base-url` | `EXTERNAL_MOCKS_BASE_URL` | `http://localhost:8085` | Base URL for `ExternalMocksFeignClient` |
| `corp.verification.client-profile-base-url` | `CLIENT_PROFILE_BASE_URL` | `http://localhost:8081` | Base URL for `ClientProfileFeignClient` |
| `corp.verification.deal-application-base-url` | `DEAL_APPLICATION_BASE_URL` | `http://localhost:8082` | Base URL for `DealApplicationFeignClient` |
| `corp.verification.idempotency-ttl` | — | `72h` | Redis `SETNX` idempotency lock TTL |
| `corp.verification.external-cache-ttl` | — | `24h` | Redis cache TTL for SPARK & BKI |
| `corp.verification.fns-cache-ttl` | — | `15m` | Redis cache TTL for FNS |
| `corp.verification.high-value-cache-bypass-threshold` | — | `100000000` | Deals strictly `> 100,000,000` bypass entity check caching |
| `corp.verification.executor-core-pool-size` | — | `8` | `externalVerificationExecutor` core threads |
| `corp.verification.executor-max-pool-size` | — | `16` | `externalVerificationExecutor` max threads |
| `corp.verification.executor-queue-capacity` | — | `100` | `LinkedBlockingQueue` capacity (`AbortPolicy`) |
| `corp.security.mock-headers-enabled` | — | `false` | Enables `LocalMockHeaderAuthenticationFilter` outside `prod` |
| `corp.security.jwt-hmac-secret` | `JWT_HMAC_SECRET` | `""` | HS256 secret (>=32 bytes) for JWT & S2S Feign tokens |
| `spring.cloud.openfeign.client.config.*.connect-timeout` | — | `1500` | Feign connect timeout (ms) for all 3 clients |
| `spring.cloud.openfeign.client.config.*.read-timeout` | — | `3000` | Feign read timeout (ms) for all 3 clients |

### Resilience4j Configuration (`fns`, `spark`, `bki`, `antifraud`)
- **CircuitBreaker (`default`):** `COUNT_BASED`, `sliding-window-size: 6`, `minimum-number-of-calls: 4`, `failure-rate-threshold: 50`, `wait-duration-in-open-state: 10s`, `permitted-number-of-calls-in-half-open-state: 2`, `automatic-transition-from-open-to-half-open-enabled: true`.
- **TimeLimiter (`default`):** `timeout-duration: ${EXT_CHECK_TIMEOUT:1500ms}`, `cancel-running-future: true`.
- **Bulkhead (`default`):** `max-concurrent-calls: 20`, `max-wait-duration: 100ms`.

---

## Security, RBAC & IDOR

Configured in `com.corpbank.integration.security.SecurityConfig` via `CorpBankHttpSecurityConfigurer`:

- **Auth Modes:** Bearer HS256 JWT by default; `LocalMockHeaderAuthenticationFilter` (`X-User-Role`, `X-User-Tab`) active only under `local-mock-auth` or `corp.security.mock-headers-enabled=true` (forbidden in `prod`).
- **Route Access:**
  - `/actuator/health`, `/actuator/health/**` -> `permitAll()`
  - `/actuator/**` -> `ROLE_MONITORING`, `ROLE_ADMIN`
  - `/api/v1/**` -> `ROLE_MANAGER`, `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`, `ROLE_AUDITOR`, `ROLE_SYSTEM`
- **S2S Feign JWT Propagation (`internalServiceJwtFeignInterceptor`):**
  - Mints a 2-minute HS256 JWT (`issuer="corpbank-internal-s2s"`, `ROLE_SYSTEM`, `serviceAccount=true`) for calls to `client-profile-client` and `deal-application-client` when `jwt-hmac-secret` is configured. Explicitly **omitted** for `external-mocks-client`.
- **IDOR Guard (`VerificationAuditController.enforceAccess`):**
  - If `principal.isManager()`: looks up the deal via `DealApplicationFeignClient` (`ROLE_SYSTEM`) and verifies `principal.tabNumber().equals(deal.managerTabNumber())` (`403 Forbidden` on mismatch, `404` if deal not found, `503` if `deal-application-service` is unavailable).
  - Non-manager roles (`ANALYST`, `UNDERWRITER`, `ADMIN`, `AUDITOR`, `SYSTEM`) bypass the deal lookup.

---

## Database Schema (PostgreSQL + Liquibase)

Schema `audit` managed by [`db.changelog-master.yaml`](src/main/resources/db/changelog/db.changelog-master.yaml) & [`001-init-audit.sql`](src/main/resources/db/changelog/001-init-audit.sql):

- **Table `audit.verification_audit`** (immutable rows, entity `VerificationAudit`, all columns `updatable = false`):
  - `audit_id UUID PRIMARY KEY`
  - `deal_id UUID NOT NULL`
  - `inn_hash VARCHAR(64) NOT NULL`
  - `verification_cycle_id INTEGER NOT NULL`
  - `source_system VARCHAR(32) NOT NULL` (`FNS`, `SPARK`, `BKI`, `ANTIFRAUD`)
  - `response_status VARCHAR(32) NOT NULL` (`OK`, `WARNING`, `STOP_FACTOR`, `DEGRADED_FALLBACK`)
  - `execution_time_ms BIGINT NOT NULL`
  - `details VARCHAR(500)` (truncated to 500 chars if exceeded)
  - `created_at TIMESTAMPTZ NOT NULL`
- **Index:** `idx_verification_audit_deal_cycle ON verification_audit (deal_id, verification_cycle_id, created_at ASC)`.

---

## Kafka Integration & DLT

- **Consumer (`DossierEventsKafkaConsumer`):**
  - Listens on `corp.documents.events` (`KafkaTopics.DOCUMENTS_EVENTS`, group `integration-gateway-service`, ack mode `manual_immediate`).
  - Handles `DossierReadyEvent` -> runs `VerificationOrchestratorService.processDossierReady(event)` -> acknowledges offset.
  - Default `@KafkaHandler` acknowledges and ignores unrelated events (e.g., `DossierInvalidatedEvent`).
- **Error Handler & DLT (`KafkaErrorHandlerConfig`):**
  - `DefaultErrorHandler` with `FixedBackOff(500L, 2L)` (500 ms interval, 2 retries / 3 total attempts) + `DeadLetterPublishingRecoverer` forwarding to `corp.documents.events.DLT` on the same partition.
- **Producer (`VerificationOrchestratorService`):**
  - Publishes `VerificationCompletedEvent` to `corp.verification.results` (`KafkaTopics.VERIFICATION_RESULTS`, keyed by `innHash`, `acks=all`, `enable.idempotence=true`, 5s `.get()` timeout).

---

## Parallel Verification, Caching & Fallbacks

### Redis Keys (`ExternalCheckCacheService`)
- **Idempotency lock:** `idemp:verify:<eventId>` -> `"LOCKED"`, TTL `72h` via `SETNX`. Released via `DELETE` if orchestration throws an exception.
- **Entity check cache:** `ext:cache:<SOURCE>:<innHash>` -> JSON `{status, details}`:
  - `FNS`: TTL `15m`
  - `SPARK` & `BKI`: TTL `24h`
  - **Never cached:** `ANTIFRAUD`, `DEGRADED_FALLBACK` results, cache hits, and any deal with `requestedAmount > 100,000,000`.
  - Redis read/write errors log warnings and degrade gracefully without failing verification.

### Resilience4j Execution (`ResilientExternalChecksClient`)
- Runs `FNS`, `SPARK`, `BKI` (cache-aside) and `ANTIFRAUD` (always live) in parallel on `externalVerificationExecutor` (`8` core / `16` max / queue `100`, threads `ext-verify-*`).
- Each call is protected by `@CircuitBreaker` + `@TimeLimiter` + `@Bulkhead`; fallback methods return `CheckExecutionOutcome(source, CheckStatus.DEGRADED_FALLBACK, 0L, "Degraded fallback triggered: ...", false)`.

### Verdict Aggregation (`VerificationDecisionAggregator`)

| Condition | Aggregated `VerificationVerdict` | Deal Transition |
| :--- | :--- | :--- |
| Any check is `STOP_FACTOR` | `AUTO_REJECT` | `REJECTED` |
| No `STOP_FACTOR`, and any check is `WARNING` or `DEGRADED_FALLBACK` (or empty statuses) | `MANUAL_REVIEW` | `UNDERWRITING` |
| All checks are `OK` | `AUTO_APPROVE` | `SIGNING` |

---

## REST API Reference

### Get Verification Audit Trail — `GET /api/v1/verifications/{dealId}`
- **Path Param:** `dealId` (`UUID`)
- **Response (`200 OK`, `List<VerificationAuditResponse>` ordered by `createdAt` ASC):**
  ```json
  [
    {
      "auditId": "22222222-2222-2222-2222-222222222222",
      "dealId": "11111111-1111-1111-1111-111111111111",
      "innHash": "...",
      "verificationCycleId": 1,
      "sourceSystem": "FNS",
      "responseStatus": "OK",
      "executionTimeMs": 14,
      "details": "Active taxpayer with no arrears or account freezes",
      "createdAt": "2026-12-02T18:00:00Z"
    }
  ]
  ```

```bash
curl -s -H "X-User-Role: ROLE_ANALYST" \
  http://localhost:8084/api/v1/verifications/<DEAL_ID>
```

---

## Error Handling

`IntegrationExceptionHandler` returns `ApiErrorResponse`:

| Exception | HTTP Status | Reason |
| :--- | :--- | :--- |
| `MethodArgumentTypeMismatchException`, `IllegalArgumentException` | `400 Bad Request` | Invalid `dealId` UUID or argument |
| `AccessDeniedException`, `AuthorizationDeniedException` | `403 Forbidden` | IDOR violation by a manager |
| `DealAuditNotFoundException` | `404 Not Found` | Deal not found during manager IDOR check |
| `UpstreamDealLookupException` | `503 Service Unavailable` | `deal-application-service` unavailable during manager IDOR check |

---

## Logging & PII Masking

[`src/main/resources/logback-spring.xml`](src/main/resources/logback-spring.xml) includes `logback-common.xml` (`%maskPii(...)`), redacting INNs, passport numbers, and labeled person names from logs.

---

## Build, Run & Docker

```bash
# Build module
./mvnw -pl integration-gateway-service -am package -DskipTests -B

# Run unit & Testcontainers integration tests (requires Docker)
./mvnw -pl integration-gateway-service test -B

# Run locally with mock headers
./mvnw -pl integration-gateway-service spring-boot:run -Dspring-boot.run.profiles=local-mock-auth
```

- **Docker (`Dockerfile`):** Multi-stage build with `eclipse-temurin:17-jdk-alpine` & `eclipse-temurin:17-jre-alpine`, runs as `appuser`, exposes `8084`.
- **Docker Compose (`../docker-compose.yml`):** Container `corp-integration-gateway`, depends on `corp-postgres`, `corp-redis`, `corp-kafka`, `corp-kafka-init`, `external-mocks-service`, `client-profile-service`, and `deal-application-service`.

---

## Test Suite

| Test Class | Type | Coverage |
| :--- | :--- | :--- |
| [`VerificationDecisionAggregatorTest`](src/test/java/com/corpbank/integration/service/VerificationDecisionAggregatorTest.java) | Unit | Precedence rules (`STOP_FACTOR` -> `AUTO_REJECT`, `WARNING`/`DEGRADED_FALLBACK`/empty -> `MANUAL_REVIEW`, all `OK` -> `AUTO_APPROVE`) |
| [`IntegrationGatewayIntegrationTest`](src/test/java/com/corpbank/integration/IntegrationGatewayIntegrationTest.java) | Integration (Testcontainers Postgres + Redis + Kafka + WireMock) | Parallel verification, FNS/SPARK/BKI caching vs live Anti-Fraud, 600M high-value deal stop factor, Redis `SETNX` dedup, TimeLimiter & CircuitBreaker open -> `DEGRADED_FALLBACK` (`MANUAL_REVIEW`, uncached), `DossierInvalidatedEvent` ignore, IDOR (`403`) |
| [`IntegrationGatewaySecurityJwtIntegrationTest`](src/test/java/com/corpbank/integration/IntegrationGatewaySecurityJwtIntegrationTest.java) | Integration (Testcontainers Postgres + Redis + Kafka + WireMock) | Rejects unsigned headers (`401`), enforces JWT manager IDOR via S2S Bearer token to `deal-application-service`, Actuator lockdown |
