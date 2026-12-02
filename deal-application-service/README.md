# Deal Application Service

Manages the corporate banking deal lifecycle, finite state machine (FSM), optimistic locking, API idempotency, Transactional Outbox publishing, and Saga compensation rollback for the B2B Corporate Banking Operations Platform (`corpbank`). Runs on port **`8082`**.

---

## Table of Contents

- [Responsibilities & Architecture](#responsibilities--architecture)
- [Tech Stack & Dependencies](#tech-stack--dependencies)
- [Configuration & Environment Variables](#configuration--environment-variables)
- [Security, RBAC & IDOR](#security-rbac--idor)
- [Domain Model & Deal Lifecycle FSM](#domain-model--deal-lifecycle-fsm)
- [Database Schema (PostgreSQL + Liquibase)](#database-schema-postgresql--liquibase)
- [Transactional Outbox & API Idempotency](#transactional-outbox--api-idempotency)
- [Kafka Consumers, DLT & Feign Integrations](#kafka-consumers-dlt--feign-integrations)
- [REST API Reference](#rest-api-reference)
- [Error Handling](#error-handling)
- [Logging & PII Masking](#logging--pii-masking)
- [Build, Run & Docker](#build-run--docker)
- [Test Suite](#test-suite)

---

## Responsibilities & Architecture

- **Deal Origination & Lifecycle:** Creates and tracks B2B deal applications (`CREDIT_LINE`, `OVERDRAFT`, `BANK_GUARANTEE`, `RKO`) in PostgreSQL schema `deals`, maintaining an immutable audit trail in `deal_status_history`.
- **FSM & 4-Eyes Control:** Enforces valid state transitions (`DealStateMachine`), role permissions, optimistic locking (`@Version` + `expectedVersion`), and maker-checker separation during underwriting.
- **Strict Transaction Boundaries:** `DealService` executes external Feign lookups to `client-profile-service` outside `@Transactional`, while `DealPersistenceService` handles short local ACID database transactions.
- **Transactional Outbox (`FOR UPDATE SKIP LOCKED`):** Persists `OutboxEvent` records in the same transaction as deal mutations and relays them asynchronously via `OutboxClaimService` / `OutboxRelayService` with HMAC-SHA256 INN partition keys (`HmacPartitionKeyGenerator`) and consecutive-failure load shedding.
- **Saga Compensation:** Listens to `corp.documents.events` (`DossierReadyEvent`, `DossierInvalidatedEvent`) and `corp.verification.results` (`VerificationCompletedEvent`), rolling deals back to `DOCS_PENDING` with an incremented `verificationCycleId` when a validated dossier document is revoked or swapped.

```mermaid
flowchart LR
  Client([API Client]) -->|"POST /api/v1/deals\n(Idempotency-Key)"| DS[DealService]
  DS -->|"GET /api/v1/clients/id/{id}\n(Outside TX)"| CP[client-profile-service :8081]
  DS -->|"ACID TX"| DPS[(PostgreSQL: deals\n+ outbox_events + api_idempotency)]
  OR[OutboxRelayService\n500ms poll] -->|"SKIP LOCKED claim"| DPS
  OR -->|"HMAC-SHA256(inn) key"| K1[(Kafka: corp.deals.events\ncorp.deals.closed)]
  K2[(Kafka: corp.documents.events\ncorp.verification.results)] --> KC[Kafka Consumers]
  KC -->|"Cycle-guarded FSM / Saga rollback"| DPS
```

---

## Tech Stack & Dependencies

- **Maven coordinates:** `com.corpbank:deal-application-service:1.0.0-SNAPSHOT` (parent: `com.corpbank:b2b-office-platform:1.0.0-SNAPSHOT`, Spring Boot `3.3.4`, Java `17`)
- **Entry point:** `com.corpbank.deal.DealApplication` (`@SpringBootApplication`, `@EnableFeignClients`, `@EnableScheduling`, `@ConfigurationPropertiesScan`)
- **Dependencies (`deal-application-service/pom.xml`):**
  - `com.corpbank:common-lib`
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-data-jpa`
  - `org.springframework.boot:spring-boot-starter-security`
  - `org.springframework.boot:spring-boot-starter-oauth2-resource-server`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `org.springframework.boot:spring-boot-starter-actuator`
  - `org.springframework.cloud:spring-cloud-starter-openfeign`
  - `org.springframework.kafka:spring-kafka`
  - `org.liquibase:liquibase-core`
  - `org.postgresql:postgresql` (`runtime`)
  - Test scope: `spring-boot-starter-test`, `spring-security-test`, `spring-kafka-test`, `testcontainers` (`junit-jupiter`, `postgresql`, `kafka`), `spring-cloud-contract-wiremock`

---

## Configuration & Environment Variables

Configured in [`src/main/resources/application.yml`](src/main/resources/application.yml) and bound to `DealApplicationProperties` (`@ConfigurationProperties(prefix = "corp.deals")`):

| Property | Env Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `server.port` | — | `8082` | HTTP server port |
| `spring.datasource.url` | `DB_URL` | `jdbc:postgresql://localhost:5432/corp_bank?currentSchema=deals` | PostgreSQL JDBC URL (`deals` schema) |
| `spring.datasource.username` | `DB_USERNAME` | `deals_user` | DB username |
| `spring.datasource.password` | `DB_PASSWORD` | `D3als_Usr2026!` | DB password |
| `spring.datasource.hikari.maximum-pool-size` | — | `15` | HikariCP max pool size |
| `spring.datasource.hikari.connection-timeout` | — | `5000` | HikariCP connection timeout (ms) |
| `spring.jpa.open-in-view` | — | `false` | OSIV disabled |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema validated against Liquibase |
| `spring.liquibase.change-log` | — | `classpath:db/changelog/db.changelog-master.yaml` | Liquibase master changelog |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `spring.kafka.consumer.group-id` | — | `deal-application-service` | Kafka consumer group |
| `spring.kafka.listener.ack-mode` | — | `record` | Per-record ack mode (`enable-auto-commit: false`) |
| `corp.deals.client-profile-base-url` | `CLIENT_PROFILE_BASE_URL` | `http://localhost:8081` | Base URL for `ClientProfileFeignClient` |
| `corp.deals.hmac-pepper` | `HMAC_PEPPER` | `corp-bank-2026-hmac-pepper-secret` | Secret pepper for `HmacPartitionKeyGenerator` |
| `corp.deals.outbox-batch-size` | — | `50` | Outbox rows claimed per poll (defaults to `50` if `<= 0`) |
| `corp.deals.outbox-send-timeout-ms` | — | `3000` | Kafka `.get()` timeout per outbox record (ms) |
| `corp.deals.outbox-max-consecutive-failures` | — | `5` | Consecutive failures before load shedding / degraded batch size `1` |
| `corp.security.mock-headers-enabled` | — | `false` | Enables `LocalMockHeaderAuthenticationFilter` outside `prod` |
| `corp.security.jwt-hmac-secret` | `JWT_HMAC_SECRET` | `""` | HS256 secret (>=32 bytes) for JWT Resource Server & S2S Feign tokens |
| `spring.cloud.openfeign.client.config.client-profile-client.connect-timeout` | — | `2000` | Feign connect timeout (ms) |
| `spring.cloud.openfeign.client.config.client-profile-client.read-timeout` | — | `3000` | Feign read timeout (ms) |
| `management.endpoints.web.exposure.include` | — | `health,info,metrics,prometheus` | Exposed Actuator endpoints |

---

## Security, RBAC & IDOR

Configured via `com.corpbank.deal.security.SecurityConfig` and `CorpBankHttpSecurityConfigurer`:

- **Zero-Trust Auth Modes:**
  - **Default / Production:** Stateless OAuth2 Resource Server verifying HS256 Bearer JWTs (`CorpBankJwtAuthenticationConverter` extracts `sub`, `tab_number`, `department_code`, `service_account`, and `roles`).
  - **Local Development (`local-mock-auth` profile or `corp.security.mock-headers-enabled=true`):** Mounts `LocalMockHeaderAuthenticationFilter` accepting `X-User-Role`, `X-User-Tab`, and `X-User-Dept`. Strictly forbidden when `prod` profile is active.
- **Route Authorization:**
  - `/actuator/health`, `/actuator/health/**` -> `permitAll()` (details hidden unless authorized).
  - `/actuator/**` -> `ROLE_MONITORING` or `ROLE_ADMIN`.
  - `/api/v1/**` -> `ROLE_MANAGER`, `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`, or `ROLE_SYSTEM`.
- **Service-to-Service (S2S) Feign JWT:** When `corp.security.jwt-hmac-secret` is configured, `clientProfileJwtFeignInterceptor` mints a 2-minute HS256 JWT (`issuer="corpbank-internal-s2s"`, `CorpBankPrincipal.ofService("deal-application-service")` with `ROLE_SYSTEM`) and attaches `Authorization: Bearer <token>` on calls to `client-profile-service`.
- **IDOR Guards:**
  - `POST /api/v1/deals`: A `ROLE_MANAGER` principal must have a non-blank `tabNumber`; if the target client already has an `activeManagerTabNumber` assigned to another manager, throws `403 Forbidden`. The created deal is bound to `principal.tabNumber()`.
  - `GET /api/v1/deals/{dealId}` & `PATCH /api/v1/deals/{dealId}/status`: A `ROLE_MANAGER` can only access/modify deals where `deal.getManagerTabNumber().equals(principal.tabNumber())` (`403` otherwise).
  - `GET /api/v1/deals`: A `ROLE_MANAGER` cannot pass a `managerTabNumber` filter differing from their own `tabNumber` (`403`), and the query is always scoped to `principal.tabNumber()`.

---

## Domain Model & Deal Lifecycle FSM

### Deal Finite State Machine (`DealStateMachine`)

Initial status upon creation is **`DOCS_PENDING`** (with an initial `DealStatusHistory` entry `NEW -> DOCS_PENDING`), `verificationCycleId = 1`.

```mermaid
stateDiagram-v2
  [*] --> DOCS_PENDING: POST /api/v1/deals (NEW -> DOCS_PENDING)
  DOCS_PENDING --> VERIFICATION: DossierReadyEvent (system)
  DOCS_PENDING --> REJECTED: MANAGER / ANALYST / UNDERWRITER / ADMIN

  VERIFICATION --> SIGNING: VerificationCompletedEvent (AUTO_APPROVE)
  VERIFICATION --> UNDERWRITING: VerificationCompletedEvent (MANUAL_REVIEW)
  VERIFICATION --> REJECTED: VerificationCompletedEvent (AUTO_REJECT)
  VERIFICATION --> DOCS_PENDING: DossierInvalidatedEvent (Saga)

  UNDERWRITING --> SIGNING: UNDERWRITER / ANALYST / ADMIN (4-eyes)
  UNDERWRITING --> REJECTED: UNDERWRITER / ANALYST / ADMIN (4-eyes)
  UNDERWRITING --> DOCS_PENDING: DossierInvalidatedEvent (Saga)

  SIGNING --> CLOSED_WON: MANAGER (owner) / ADMIN
  SIGNING --> REJECTED: MANAGER / UNDERWRITER / ANALYST / ADMIN
  SIGNING --> DOCS_PENDING: DossierInvalidatedEvent (Saga)

  CLOSED_WON --> [*]
  REJECTED --> [*]
```

- **Automated-only transitions:** `DOCS_PENDING -> VERIFICATION`, all `VERIFICATION -> *`, and all `* -> DOCS_PENDING` are blocked for HTTP operators (`403 Forbidden`).
- **4-Eyes Principle (`UNDERWRITING -> SIGNING | REJECTED`):** Requires `ROLE_UNDERWRITER`, `ROLE_ANALYST`, or `ROLE_ADMIN`, a non-blank `principal.tabNumber()`, and `principal.tabNumber() != deal.getManagerTabNumber()` (`403` if maker == checker).
- **Deal Closure (`SIGNING -> CLOSED_WON`):** Restricted to the assigned manager (`principal.isManager()`) or `ROLE_ADMIN`.
- **Saga Rollback Eligible States:** `VERIFICATION`, `UNDERWRITING`, `SIGNING`. Terminal states (`CLOSED_WON`, `REJECTED`) cannot transition further.

---

## Database Schema (PostgreSQL + Liquibase)

Schema: `deals` (managed by [`db.changelog-master.yaml`](src/main/resources/db/changelog/db.changelog-master.yaml)):

1. **`deals.deals`** ([`001-init-deals.sql`](src/main/resources/db/changelog/001-init-deals.sql))
   - Columns: `deal_id UUID PK`, `client_id UUID NOT NULL`, `inn_hash VARCHAR(64) NOT NULL`, `product_type VARCHAR(32) NOT NULL`, `requested_amount NUMERIC(19,2) NOT NULL`, `approved_amount NUMERIC(19,2)`, `currency VARCHAR(3) NOT NULL`, `term_months INTEGER NOT NULL`, `status VARCHAR(32) NOT NULL`, `verification_cycle_id INTEGER NOT NULL DEFAULT 1`, `rejection_reason VARCHAR(1000)`, `manager_tab_number VARCHAR(64) NOT NULL`, `analyst_tab_number VARCHAR(64)`, `created_at TIMESTAMPTZ NOT NULL`, `updated_at TIMESTAMPTZ NOT NULL`, `version BIGINT NOT NULL DEFAULT 0` (`@Version`).
   - Indexes: `idx_deals_created_id (created_at DESC, deal_id DESC)`, `idx_deals_filters (status, product_type, manager_tab_number)`.
2. **`deals.deal_status_history`** ([`001-init-deals.sql`](src/main/resources/db/changelog/001-init-deals.sql))
   - Columns: `history_id UUID PK`, `deal_id UUID NOT NULL FK -> deals(deal_id)`, `from_status VARCHAR(32)`, `to_status VARCHAR(32) NOT NULL`, `changed_by VARCHAR(64) NOT NULL`, `changed_at TIMESTAMPTZ NOT NULL`, `comment VARCHAR(1000)`.
   - Index: `idx_deal_status_history_deal_time (deal_id, changed_at ASC)`.
3. **`deals.outbox_events`** ([`001-init-deals.sql`](src/main/resources/db/changelog/001-init-deals.sql))
   - Columns: `event_id UUID PK`, `aggregate_id UUID NOT NULL`, `partition_key VARCHAR(64) NOT NULL`, `topic VARCHAR(128) NOT NULL`, `payload JSONB NOT NULL`, `status VARCHAR(16) NOT NULL` (`NEW`, `CLAIMED`, `SENT`, `FAILED`), `retry_count INTEGER NOT NULL DEFAULT 0`, `created_at TIMESTAMPTZ NOT NULL`.
   - Partial index: `idx_outbox_new_created (created_at ASC) WHERE status = 'NEW'`.
4. **`deals.api_idempotency`** ([`002-deals-idempotency.sql`](src/main/resources/db/changelog/002-deals-idempotency.sql))
   - Columns: `idempotency_key VARCHAR(128) PK`, `request_hash VARCHAR(64) NOT NULL`, `response_deal_id UUID NOT NULL`, `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`, `expires_at TIMESTAMPTZ NOT NULL`.
   - Index: `idx_api_idempotency_expires_at (expires_at)`.

---

## Transactional Outbox & API Idempotency

### Transactional Outbox (`OutboxClaimService`, `OutboxRelayService`)
- `DealPersistenceService` writes `OutboxEvent` rows in the same ACID transaction as deal creation (`DealCreatedEvent` -> `corp.deals.events`) and status updates (`DealStatusChangedEvent` -> `corp.deals.events`; plus `DealClosedEvent` -> `corp.deals.closed` when transitioning to `CLOSED_WON`).
- `OutboxRelayService` polls every `500 ms` (`@Scheduled(fixedDelay = 500)`) **without** `@Transactional`:
  1. `OutboxClaimService.claimNextBatch(batchSize)` claims `NEW` events via `SELECT * FROM deals.outbox_events WHERE status = 'NEW' ORDER BY created_at ASC FOR UPDATE SKIP LOCKED LIMIT :limit` and sets status to `CLAIMED`.
  2. `OutboxRelayService` sends each `CorpBankEvent` to Kafka keyed by `innHash` (`HMAC-SHA256(inn, pepper)`) and blocks up to `outboxSendTimeoutMs` (`3000 ms`).
  3. Sent IDs are marked `SENT`. Failed IDs increment `retryCount` and return to `NEW` (or `FAILED` at `MAX_RETRIES = 10`).
  4. **Load Shedding:** If `consecutiveFailures` reaches `outboxMaxConsecutiveFailures` (`5`), remaining events in the batch are shed back to `NEW` without incrementing `retryCount`, and subsequent ticks drop to batch size `1` until a send succeeds.

### API Idempotency (`ApiIdempotency`)
- `POST /api/v1/deals` requires header `Idempotency-Key` (max 128 chars) and caches outcomes for **24 hours** (`IDEMPOTENCY_TTL`).
- Computes a SHA-256 `requestHash` over `actorIdentifier|clientId|productType|requestedAmount(scale=2)|currency|termMonths|managerTabNumber`.
- Active matching key returns `200 OK` with the previously created `DealResponse`; same key with a different payload returns `409 Conflict` (`IdempotencyConflictException`); expired keys are purged and re-processed.

---

## Kafka Consumers, DLT & Feign Integrations

- **Kafka Producer Config:** `acks=all`, `enable.idempotence=true`, `StringSerializer` / `JsonSerializer`.
  - Topics produced: `corp.deals.events` (`DealCreatedEvent`, `DealStatusChangedEvent`), `corp.deals.closed` (`DealClosedEvent`).
- **Kafka Consumer Error Handling (`KafkaErrorHandlerConfig`):** `DefaultErrorHandler` with `FixedBackOff(500L, 2L)` (2 retries / 3 total attempts) and `DeadLetterPublishingRecoverer` forwarding to `<topic>.DLT` on the same partition.
- **Consumed Topics:**
  - `corp.documents.events` (`DocumentEventsKafkaConsumer`, group `deal-application-service`):
    - `DossierReadyEvent`: if `verificationCycleId == deal.getVerificationCycleId()` and status is `DOCS_PENDING`, transitions to `VERIFICATION` (`changedBy="SYSTEM_DOSSIER"`).
    - `DossierInvalidatedEvent`: if non-terminal and status is `VERIFICATION`, `UNDERWRITING`, or `SIGNING`, rolls back to `DOCS_PENDING` (`changedBy="SYSTEM_SAGA"`) and bumps `verificationCycleId = Math.max(current + 1, newCycleId)`; if already `DOCS_PENDING`, syncs `verificationCycleId` upward.
  - `corp.verification.results` (`VerificationResultsKafkaConsumer`, group `deal-application-service`):
    - `VerificationCompletedEvent`: ignores terminal deals and stale `verificationCycleId != deal.getVerificationCycleId()`. Maps `AUTO_APPROVE -> SIGNING` (defaults `approvedAmount` to `requestedAmount` if null), `MANUAL_REVIEW -> UNDERWRITING`, `AUTO_REJECT -> REJECTED` (sets `rejectionReason = event.summary()`).
- **Feign Client (`ClientProfileFeignClient`):**
  - Calls `GET /api/v1/clients/id/{clientId}` with `X-User-Role: ROLE_SYSTEM` (and S2S JWT if configured).
  - Maps `404` to `422 Unprocessable Entity` (`ClientNotFoundForDealException`) and other Feign failures to `502 Bad Gateway` (`ClientLookupException`).

---

## REST API Reference

Base path: `/api/v1/deals`

### 1. Create Deal — `POST /api/v1/deals`
- **Required Header:** `Idempotency-Key` (`@NotBlank`, max 128 chars)
- **Request Body (`DealCreateRequest`):**
  - `clientId` (`UUID`, `@NotNull`)
  - `productType` (`ProductType`: `CREDIT_LINE | OVERDRAFT | BANK_GUARANTEE | RKO`, `@NotNull`)
  - `requestedAmount` (`BigDecimal`, `@NotNull`, `@Positive`, `@Digits(integer=17, fraction=2)`)
  - `currency` (`String`, `@NotBlank`, `@ValidCurrency`: `RUB | USD | EUR | CNY`)
  - `termMonths` (`int`, `@Min(1)`, `@Max(360)`)
  - `managerTabNumber` (`String`, optional, `@Size(max=64)`, ignored/overridden for `ROLE_MANAGER`)
- **Responses:** `201 Created` (new) or `200 OK` (idempotent replay) with `DealResponse`.

```bash
curl -s -X POST http://localhost:8082/api/v1/deals \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: deal-req-001" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d '{
    "clientId": "11111111-1111-1111-1111-111111111111",
    "productType": "CREDIT_LINE",
    "requestedAmount": 25000000.00,
    "currency": "RUB",
    "termMonths": 24
  }'
```

### 2. Get Deal — `GET /api/v1/deals/{dealId}`
- **Response (`200 OK`):** `DealResponse` including full `history` (`List<DealStatusHistoryResponse>`).

### 3. Update Deal Status — `PATCH /api/v1/deals/{dealId}/status`
- **Request Body (`DealStatusUpdateRequest`):**
  - `targetStatus` (`DealStatus`, `@NotNull`)
  - `expectedVersion` (`Long`, `@NotNull`)
  - `approvedAmount` (`BigDecimal`, optional, `@Positive`, `@Digits(integer=17, fraction=2)`, must not exceed `requestedAmount`)
  - `rejectionReason` (`String`, optional, `@Size(max=1000)`; **required** when `targetStatus == REJECTED`, and `approvedAmount` must be `null`)
  - `comment` (`String`, optional, `@Size(max=1000)`)
- **Response (`200 OK`):** Updated `DealResponse` with incremented `version`.

```bash
curl -s -X PATCH http://localhost:8082/api/v1/deals/<DEAL_ID>/status \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d '{
    "targetStatus": "CLOSED_WON",
    "expectedVersion": 2,
    "approvedAmount": 25000000.00,
    "comment": "Client signed credit agreement"
  }'
```

### 4. List Deals (Keyset Pagination) — `GET /api/v1/deals`
- **Query params:** `status` (`DealStatus`), `productType` (`ProductType`), `managerTabNumber` (`String`), `cursor` (`String`, URL-safe Base64 `(createdAt, dealId)` token), `limit` (`int`, default `20`, clamped to `1..100`).
- **Response (`200 OK`):** `CursorPageResponse<DealResponse>` (`items`, `nextCursor`, `hasNext`).

---

## Error Handling

`DealExceptionHandler` returns RFC 7807 `ApiErrorResponse`:

| Exception | HTTP Status | Reason |
| :--- | :--- | :--- |
| `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` | `400 Bad Request` | `VALIDATION_FAILED` with `errors[]` |
| `InvalidCursorException`, `HttpMessageNotReadableException`, `MissingRequestHeaderException`, `IllegalArgumentException` | `400 Bad Request` | Malformed cursor/body, missing `Idempotency-Key`, invalid business arguments (e.g. `approvedAmount > requestedAmount`) |
| `DealAccessDeniedException`, `AccessDeniedException`, `AuthorizationDeniedException` | `403 Forbidden` | IDOR violation, insufficient role, 4-eyes violation, or operator attempting system-only transition |
| `DealNotFoundException` | `404 Not Found` | Deal does not exist |
| `OptimisticLockingFailureException`, `IllegalDealTransitionException`, `IdempotencyConflictException` | `409 Conflict` | Stale `expectedVersion`, invalid FSM transition, or `Idempotency-Key` reused with different payload |
| `ClientNotFoundForDealException` | `422 Unprocessable Entity` | Target `clientId` not found in `client-profile-service` |
| `ClientLookupException` | `502 Bad Gateway` | `client-profile-service` communication error |

---

## Logging & PII Masking

[`src/main/resources/logback-spring.xml`](src/main/resources/logback-spring.xml) includes `logback-common.xml` from `common-lib` (`%maskPii(...)`), and Kafka keys use `HmacPartitionKeyGenerator` (`HMAC-SHA256`) so raw INNs never appear in logs or Kafka broker metadata.

---

## Build, Run & Docker

```bash
# Build module
./mvnw -pl deal-application-service -am package -DskipTests -B

# Run tests (requires Docker for Testcontainers)
./mvnw -pl deal-application-service test -B

# Run locally with mock headers enabled
./mvnw -pl deal-application-service spring-boot:run -Dspring-boot.run.profiles=local-mock-auth
```

- **Docker (`Dockerfile`):** Multi-stage build with `eclipse-temurin:17-jdk-alpine` & `eclipse-temurin:17-jre-alpine`, runs as `appuser`, exposes `8082`.
- **Docker Compose (`../docker-compose.yml`):** Container `corp-deal-application`, depends on healthy `corp-postgres`, `corp-kafka`, `corp-kafka-init`, and `client-profile-service`.

---

## Test Suite

| Test Class | Type | Coverage |
| :--- | :--- | :--- |
| [`DealStateMachineTest`](src/test/java/com/corpbank/deal/domain/DealStateMachineTest.java) | Unit | Valid/illegal/terminal FSM transitions, operator role matrix, 4-eyes principle, rollback-eligible states |
| [`OutboxRelayServiceUnitTest`](src/test/java/com/corpbank/deal/outbox/OutboxRelayServiceUnitTest.java) | Unit (Mockito) | Consecutive Kafka failure threshold, batch load shedding without retry penalty, degraded `batchSize=1` mode |
| [`DealApplicationIntegrationTest`](src/test/java/com/corpbank/deal/DealApplicationIntegrationTest.java) | Integration (Testcontainers Postgres + Kafka + WireMock) | Idempotency (`201`/`200`/`409`/`400`), outbox relay with HMAC keys, FSM & 4-eyes, Saga rollback & stale cycle rejection, optimistic locking (`409`), keyset pagination |
| [`DealSecurityJwtIntegrationTest`](src/test/java/com/corpbank/deal/DealSecurityJwtIntegrationTest.java) | Integration (Testcontainers + WireMock) | Rejects unsigned mock headers (`401`), verifies HS256 JWT auth & S2S Feign JWT propagation (`ROLE_SYSTEM`), Actuator lockdown |
