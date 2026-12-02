# Client Profile Service

Master Data Management (MDM) client registry for Legal Entities (`LEGAL_ENTITY`) and Individual Entrepreneurs (`IE`), corporate holdings, manager assignments, Redis cache-aside lookup with MDM fallback, RBAC/IDOR guards, and keyset cursor pagination for the B2B Corporate Banking Operations Platform (`corpbank`). Runs on port **`8081`**.

---

## Table of Contents

- [Responsibilities & Architecture](#responsibilities--architecture)
- [Tech Stack & Dependencies](#tech-stack--dependencies)
- [Configuration & Environment Variables](#configuration--environment-variables)
- [Security, RBAC & IDOR](#security-rbac--idor)
- [Domain Model & Database Schema](#domain-model--database-schema)
- [Caching, MDM Fallback & Concurrency](#caching-mdm-fallback--concurrency)
- [REST API Reference](#rest-api-reference)
- [Error Handling](#error-handling)
- [Logging & PII Masking](#logging--pii-masking)
- [Build, Run & Docker](#build-run--docker)
- [Test Suite](#test-suite)

---

## Responsibilities & Architecture

- **Polymorphic Client Master Cards:** Stores `LEGAL_ENTITY` (10-digit INN, 13-digit OGRN, 9-digit KPP, holding link) and `IE` (12-digit INN, 15-digit OGRNIP, personal details, birth date) using JPA `JOINED` inheritance in PostgreSQL schema `client_profile`.
- **Cache-Aside + MDM Lookup Fallback:** `GET /api/v1/clients/{inn}` checks Redis (`client:card:{inn}`, TTL `20m`) -> PostgreSQL -> `external-mocks-service` MDM endpoint (`GET /mock/mdm/organizations/{inn}`), validates tax checksums and subtype fields, persists idempotently, and warms Redis.
- **Strict Transaction Boundaries:** `ClientService` contains zero `@Transactional` annotations so Redis and Feign HTTP I/O never hold HikariCP database connections open; `ClientPersistenceService` owns all local ACID transactions.
- **Keyset Cursor Pagination:** `GET /api/v1/clients` uses Base64 `(createdAt, clientId)` cursors (`CursorCodec`) and batched secondary queries to avoid SQL `OFFSET` degradation and N+1 queries.

```mermaid
flowchart LR
  API([API Client]) --> CS[ClientService\n(No @Transactional)]
  CS -->|"1. Check client:card:{inn}"| R[(Redis 7.4\nTTL 20m)]
  CS -->|"2. Query / Persist TX"| CPS[ClientPersistenceService]
  CPS --> PG[(PostgreSQL:\nclient_profile)]
  CS -->|"3. Fallback on miss\n(Outside TX)"| MDM[MDM Mock :8085]
```

---

## Tech Stack & Dependencies

- **Maven coordinates:** `com.corpbank:client-profile-service:1.0.0-SNAPSHOT` (parent: `com.corpbank:b2b-office-platform:1.0.0-SNAPSHOT`, Spring Boot `3.3.4`, Java `17`)
- **Entry point:** `com.corpbank.client.ClientProfileApplication` (`@SpringBootApplication`, `@EnableFeignClients`, `@ConfigurationPropertiesScan`)
- **Dependencies (`client-profile-service/pom.xml`):**
  - `com.corpbank:common-lib`
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-data-jpa`
  - `org.springframework.boot:spring-boot-starter-data-redis`
  - `org.springframework.boot:spring-boot-starter-security`
  - `org.springframework.boot:spring-boot-starter-oauth2-resource-server`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `org.springframework.boot:spring-boot-starter-actuator`
  - `org.springframework.cloud:spring-cloud-starter-openfeign`
  - `org.liquibase:liquibase-core`
  - `org.postgresql:postgresql` (`runtime`)
  - Test scope: `spring-boot-starter-test`, `spring-security-test`, `testcontainers` (`junit-jupiter`, `postgresql`), `spring-cloud-contract-wiremock`

---

## Configuration & Environment Variables

Configured in [`src/main/resources/application.yml`](src/main/resources/application.yml) and bound to `ClientProfileProperties` (`@ConfigurationProperties(prefix = "corp.client")`):

| Property | Env Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `server.port` | — | `8081` | HTTP server port |
| `spring.datasource.url` | `DB_URL` | `jdbc:postgresql://localhost:5432/corp_bank?currentSchema=client_profile` | PostgreSQL JDBC URL (`client_profile` schema) |
| `spring.datasource.username` | `DB_USERNAME` | `profile_user` | DB username |
| `spring.datasource.password` | `DB_PASSWORD` | `Pr0f1le_Usr2026!` | DB password |
| `spring.datasource.hikari.maximum-pool-size` | — | `15` | HikariCP max pool size |
| `spring.datasource.hikari.connection-timeout` | — | `5000` | HikariCP connection timeout (ms) |
| `spring.jpa.open-in-view` | — | `false` | OSIV disabled |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema validated against Liquibase |
| `spring.liquibase.change-log` | — | `classpath:db/changelog/db.changelog-master.yaml` | Liquibase master changelog |
| `spring.data.redis.host` | `REDIS_HOST` | `localhost` | Redis hostname |
| `spring.data.redis.port` | `REDIS_PORT` | `6379` | Redis port |
| `spring.data.redis.password` | `REDIS_PASSWORD` | `R3d1s_C@che2026!` | Redis password |
| `spring.data.redis.timeout` | — | `2000ms` | Redis command timeout |
| `corp.client.mdm-base-url` | `MDM_BASE_URL` | `http://localhost:8085` | MDM Feign client base URL |
| `corp.client.cache-ttl` | — | `20m` | Client card Redis TTL (defaults to `20m` if null) |
| `corp.security.mock-headers-enabled` | — | `false` | Enables `LocalMockHeaderAuthenticationFilter` outside `prod` |
| `corp.security.jwt-hmac-secret` | `JWT_HMAC_SECRET` | `""` | HS256 secret (>=32 bytes) for JWT Resource Server |
| `spring.cloud.openfeign.client.config.mdm-client.connect-timeout` | — | `2000` | Feign connect timeout (ms) |
| `spring.cloud.openfeign.client.config.mdm-client.read-timeout` | — | `3000` | Feign read timeout (ms) |
| `management.endpoints.web.exposure.include` | — | `health,info,metrics,prometheus` | Exposed Actuator endpoints |

---

## Security, RBAC & IDOR

Configured in `com.corpbank.client.security.SecurityConfig` via `CorpBankHttpSecurityConfigurer`:

- **Auth Modes:** Bearer HS256 JWT by default; `LocalMockHeaderAuthenticationFilter` (`X-User-Role`, `X-User-Tab`, `X-User-Dept`) active only under `local-mock-auth` profile or `corp.security.mock-headers-enabled=true` (strictly forbidden when `prod` is active).
- **Route Access:**
  - `/actuator/health`, `/actuator/health/**` -> `permitAll()` (details hidden unless authorized)
  - `/actuator/**` -> `ROLE_MONITORING`, `ROLE_ADMIN`
  - `/api/v1/**` -> `ROLE_MANAGER`, `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`, `ROLE_SYSTEM`
- **Method-Level RBAC:**
  - `PUT /api/v1/clients/{inn}/manager`: `@PreAuthorize("hasAnyRole('ANALYST', 'UNDERWRITER', 'ADMIN', 'SYSTEM')")` (plus service-layer guard rejecting `ROLE_MANAGER` with `403`).
  - `POST /api/v1/holdings`: `@PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")`.
- **IDOR Guards (`ClientService`):**
  - `POST /api/v1/clients`: If caller is `ROLE_MANAGER`, `managerTabNumber` (if supplied) must match `principal.tabNumber()` (`403` otherwise); if omitted, `principal.tabNumber()` is auto-assigned.
  - `GET /api/v1/clients/{inn}` & `GET /api/v1/clients/id/{clientId}`: Evaluated **even on Redis cache hits** — a `ROLE_MANAGER` must have `principal.tabNumber().equals(client.activeManagerTabNumber())` (`403` otherwise). On MDM fallback, if a `ROLE_MANAGER` triggers lookup for an unassigned client, their `tabNumber` is assigned on upsert.
  - `GET /api/v1/clients`: A `ROLE_MANAGER` cannot filter by another manager's `managerTabNumber` (`403`) and is always scoped to `principal.tabNumber()`.

---

## Domain Model & Database Schema

Schema `client_profile` managed by [`db.changelog-master.yaml`](src/main/resources/db/changelog/db.changelog-master.yaml) & [`001-init-client-profile.sql`](src/main/resources/db/changelog/001-init-client-profile.sql):

| Table | Key Columns & Constraints | Purpose |
| :--- | :--- | :--- |
| `holdings` | `holding_id UUID PK`, `holding_name VARCHAR(255)`, `head_company_id UUID`, `created_at TIMESTAMPTZ` | Corporate group / holding structures |
| `clients` | `client_id UUID PK`, `entity_type VARCHAR(32)`, `inn VARCHAR(12) UNIQUE (uq_clients_inn)`, `ogrn VARCHAR(15)`, `okved_main VARCHAR(32)`, `segment VARCHAR(64)`, `risk_level VARCHAR(32)`, `mdm_synced_at TIMESTAMPTZ`, `created_at TIMESTAMPTZ`, `version BIGINT` (`@Version`) | Base client table (`JOINED` inheritance root) |
| `legal_entities` | `client_id UUID PK FK -> clients`, `full_name VARCHAR(500)`, `short_name VARCHAR(255)`, `kpp VARCHAR(9)`, `holding_id UUID FK -> holdings` | Legal entity details (`LEGAL_ENTITY`) |
| `individual_entrepreneurs` | `client_id UUID PK FK -> clients`, `last_name VARCHAR(120)`, `first_name VARCHAR(120)`, `middle_name VARCHAR(120)`, `birth_date DATE` | Individual entrepreneur details (`IE`) |
| `manager_assignments` | `assignment_id UUID PK`, `client_id UUID FK -> clients`, `manager_tab_number VARCHAR(64)`, `department_code VARCHAR(64)`, `is_active BOOLEAN`, `assigned_at TIMESTAMPTZ` | Historical & active manager ownership |

**Key Indexes:**
- `uq_active_manager_per_client`: `UNIQUE (client_id) WHERE is_active = true` (partial unique index guaranteeing at most one active manager per client)
- `idx_clients_created_id`: `(created_at DESC, client_id DESC)` (supports keyset pagination)
- `idx_clients_segment`: `(segment)`
- `idx_manager_assignments_tab_active`: `(manager_tab_number, is_active)`

---

## Caching, MDM Fallback & Concurrency

- **Redis Card Cache (`ClientCardCacheService`):**
  - Key: `client:card:<inn>`, TTL: `corp.client.cache-ttl` (`20m`).
  - Resilient to Redis downtime or corrupted JSON (corrupted keys are evicted and treated as cache misses; Redis exceptions log warnings without failing requests).
  - Evicted and refreshed on `PUT /api/v1/clients/{inn}/manager` manager reassignment.
- **MDM Fallback (`MdmFeignClient` + `ClientService`):**
  - Calls `GET ${corp.client.mdm-base-url}/mock/mdm/organizations/{inn}`.
  - `404` from MDM -> `404 Not Found` (`ClientNotFoundException`); other Feign errors -> `503 Service Unavailable` (`ExternalMdmException`).
  - Validates incoming MDM DTO via Bean Validation, `TaxIdChecksums` (10-digit INN / 13-digit OGRN for `LEGAL_ENTITY`; 12-digit INN / 15-digit OGRNIP for `IE`), KPP, and mandatory subtype fields (`503` if invalid/incomplete).
- **Concurrent Manager Reassignment:**
  - `ClientPersistenceService.assignManager` acquires `PESSIMISTIC_WRITE` on the `Client` row (`findByInnForUpdate`), executes `deactivateActiveByClientId` (`@Modifying(clearAutomatically = true, flushAutomatically = true)`), reloads the full `Client` subtype, and inserts the new active `ManagerAssignment` without violating `uq_active_manager_per_client`.

---

## REST API Reference

### Clients (`/api/v1/clients`)

#### 1. Create Client — `POST /api/v1/clients`
Accepts polymorphic JSON discriminated by `entityType` (`LEGAL_ENTITY` or `IE`), returning `201 Created` (`ClientResponse`).

- **`LEGAL_ENTITY` fields (`LegalEntityCreateRequest`):**
  - `inn` (`10` digits, `@ValidInn(LEGAL_ENTITY_10)`), `ogrn` (`13` digits, `@ValidOgrn(OGRN_13)`), `kpp` (`9` digits), `fullName`, `shortName`, `holdingId` (optional `UUID`), `okvedMain`, `segment`, `riskLevel` (optional, defaults `"LOW"`), `managerTabNumber` (optional), `departmentCode` (optional, defaults `"CORP_HQ"` when manager assigned).
- **`IE` fields (`IeCreateRequest`):**
  - `inn` (`12` digits, `@ValidInn(IE_12)`), `ogrn` (`15` digits, `@ValidOgrn(OGRNIP_15)`), `lastName`, `firstName`, `middleName` (optional), `birthDate` (`@NotNull`, `@Past`), `okvedMain`, `segment`, `riskLevel` (optional, defaults `"LOW"`), `managerTabNumber` (optional), `departmentCode` (optional).

```bash
curl -s -X POST http://localhost:8081/api/v1/clients \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d '{
    "entityType": "LEGAL_ENTITY",
    "inn": "7710123456",
    "ogrn": "1027700132195",
    "kpp": "771001001",
    "fullName": "AO Alpha Corporate Finance",
    "shortName": "Alpha Corp",
    "okvedMain": "64.19",
    "segment": "LARGE",
    "riskLevel": "LOW",
    "departmentCode": "CORP-MSK"
  }'
```

#### 2. Get Client by INN (Cache + MDM Fallback) — `GET /api/v1/clients/{inn}`
- **Path Param:** `inn` — `^(\d{10}|\d{12})$` + `@ValidInn` checksum.
- **Response (`200 OK`):** `ClientResponse`.

#### 3. Get Client by UUID — `GET /api/v1/clients/id/{clientId}`
- **Path Param:** `clientId` (`UUID`).
- **Response (`200 OK`):** `ClientResponse` (direct DB lookup; used internally by `deal-application-service` and `integration-gateway-service`).

#### 4. Assign / Reassign Manager — `PUT /api/v1/clients/{inn}/manager`
- **Roles:** `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`, `ROLE_SYSTEM`
- **Body (`ManagerAssignRequest`):** `{ "managerTabNumber": "MGR002", "departmentCode": "CORP-SPB" }` (both `@NotBlank`).
- **Response (`200 OK`):** Updated `ClientResponse`.

#### 5. List Clients (Keyset Pagination) — `GET /api/v1/clients`
- **Query Params:** `managerTabNumber` (optional), `segment` (optional), `cursor` (optional Base64 `(createdAt, clientId)` token), `limit` (`int`, default `20`, clamped to `1..100`).
- **Response (`200 OK`):** `CursorPageResponse<ClientResponse>` (`items`, `nextCursor`, `hasNext`).

### Holdings (`/api/v1/holdings`)

#### 6. Create Holding — `POST /api/v1/holdings`
- **Roles:** `ROLE_ADMIN`, `ROLE_ANALYST`
- **Body (`HoldingCreateRequest`):** `{ "holdingName": "Alpha Group", "headCompanyId": "<optional UUID>" }`
- **Response (`201 Created`):** `HoldingResponse` (`holdingId`, `holdingName`, `headCompanyId`, `createdAt`).

#### 7. List Holdings — `GET /api/v1/holdings`
- **Response (`200 OK`):** `List<HoldingResponse>` ordered by `createdAt` descending.

---

## Error Handling

`ClientExceptionHandler` returns RFC 7807 `ApiErrorResponse`:

| Exception | HTTP Status | Reason |
| :--- | :--- | :--- |
| `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` | `400 Bad Request` | `VALIDATION_FAILED` (`errors[]`) |
| `InvalidCursorException`, `HttpMessageNotReadableException`, `IllegalArgumentException` | `400 Bad Request` | Malformed cursor or request body |
| `ClientAccessDeniedException`, `AccessDeniedException`, `AuthorizationDeniedException` | `403 Forbidden` | IDOR violation or manager attempting restricted endpoint |
| `ClientNotFoundException`, `HoldingNotFoundException` | `404 Not Found` | Client/holding/head company not found (including MDM `404`) |
| `DuplicateClientException` | `409 Conflict` | Client with same INN already exists (`uq_clients_inn`) |
| `ExternalMdmException` | `503 Service Unavailable` | MDM unavailable or returned invalid organization payload |

---

## Logging & PII Masking

[`src/main/resources/logback-spring.xml`](src/main/resources/logback-spring.xml) includes `logback-common.xml` (`%maskPii(...)`), and `Client.toString()` explicitly masks INNs via `PiiMaskingUtils.maskInn`.

---

## Build, Run & Docker

```bash
# Build module
./mvnw -pl client-profile-service -am package -DskipTests -B

# Run tests (requires Docker for PostgreSQL & Redis Testcontainers)
./mvnw -pl client-profile-service test -B

# Run locally with mock headers
./mvnw -pl client-profile-service spring-boot:run -Dspring-boot.run.profiles=local-mock-auth
```

- **Docker (`Dockerfile`):** Multi-stage build with `eclipse-temurin:17-jdk-alpine` & `eclipse-temurin:17-jre-alpine`, runs as `appuser`, exposes `8081`.
- **Docker Compose (`../docker-compose.yml`):** Container `corp-client-profile`, depends on `corp-postgres`, `corp-redis`, and `external-mocks-service`.

---

## Test Suite

| Test Class | Type | Coverage |
| :--- | :--- | :--- |
| [`ClientServiceUnitTest`](src/test/java/com/corpbank/client/service/ClientServiceUnitTest.java) | Unit (Mockito) | Redis cache hit, IDOR enforcement on cache hits, MDM fallback + persist + cache, invalid MDM payload rejection, cross-manager list restriction |
| [`ClientControllerWebMvcTest`](src/test/java/com/corpbank/client/controller/ClientControllerWebMvcTest.java) | `@WebMvcTest` | `401` on missing auth, polymorphic `LEGAL_ENTITY`/`IE` validation (KPP, INN length, INN checksum) |
| [`ClientProfileIntegrationTest`](src/test/java/com/corpbank/client/ClientProfileIntegrationTest.java) | Integration (Testcontainers Postgres + Redis + WireMock) | IDOR + Redis cache hit (`0` SQL queries), MDM fallback, sequential & 6-thread concurrent manager reassignment (`uq_active_manager_per_client`), holding RBAC, keyset pagination without N+1 |
| [`ClientSecurityJwtIntegrationTest`](src/test/java/com/corpbank/client/ClientSecurityJwtIntegrationTest.java) | Integration (Testcontainers Postgres + Redis) | Rejects unsigned mock headers (`401`), authenticates HS256 JWT & `tab_number` claim, Actuator health/metrics lockdown |
