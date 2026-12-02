# Reporting & Export Service

Provides read-only, memory-bounded streaming Excel (`.xlsx`) exports and deal funnel SLA analytics for the B2B Corporate Banking Operations Platform (`corpbank`). Runs on port **`8086`**.

---

## Table of Contents

- [Responsibilities & Architecture](#responsibilities--architecture)
- [Tech Stack & Dependencies](#tech-stack--dependencies)
- [Configuration & Environment Variables](#configuration--environment-variables)
- [Security, RBAC & Manager Scoping](#security-rbac--manager-scoping)
- [Data Access, SLA Math & Streaming Export](#data-access-sla-math--streaming-export)
- [REST API Reference](#rest-api-reference)
- [Error Handling](#error-handling)
- [Logging & PII Masking](#logging--pii-masking)
- [Build, Run & Docker](#build-run--docker)
- [Test Suite](#test-suite)

---

## Responsibilities & Architecture

- **Streaming Excel Export (`SXSSFWorkbook`):** Streams arbitrarily large deal result sets directly to the HTTP response using `ResultSet.TYPE_FORWARD_ONLY` (`fetchSize = 500`) inside a `@Transactional(readOnly = true)` boundary and `SXSSFWorkbook(100)` with temporary file compression (`setCompressTempFiles(true)`), avoiding OOM on tens of thousands of rows.
- **Funnel SLA Analytics:** Aggregates deal counts by status, average document-pending stage hours, average underwriting stage hours, average total cycle days, and SLA breach counts using PostgreSQL window functions (`LEAD(...) OVER (...)`).
- **Least-Privilege Read-Only Access:** Connects to PostgreSQL as `reporting_user` (`hikari.read-only: true`) with `SELECT`-only grants across `client_profile` and `deals` schemas.
- **PII Masking & Export Audit:** Masks taxpayer INNs (`7707******`) in Excel outputs via `PiiMaskingUtils.maskInn`, and records export actions in an in-memory bounded audit deque (`100` entries max) and dedicated `EXPORT_AUDIT` logger.

---

## Tech Stack & Dependencies

- **Maven coordinates:** `com.corpbank:reporting-export-service:1.0.0-SNAPSHOT` (parent: `com.corpbank:b2b-office-platform:1.0.0-SNAPSHOT`, Spring Boot `3.3.4`, Java `17`)
- **Entry point:** `com.corpbank.reporting.ReportingExportApplication` (`@SpringBootApplication`, `@ConfigurationPropertiesScan`)
- **Dependencies (`reporting-export-service/pom.xml`):**
  - `com.corpbank:common-lib`
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-jdbc`
  - `org.springframework.boot:spring-boot-starter-security`
  - `org.springframework.boot:spring-boot-starter-oauth2-resource-server`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `org.springframework.boot:spring-boot-starter-actuator`
  - `org.apache.poi:poi-ooxml` (`5.3.0`)
  - `org.postgresql:postgresql` (`runtime`)
  - Test scope: `spring-boot-starter-test`, `spring-security-test`, `testcontainers` (`junit-jupiter`, `postgresql`)

---

## Configuration & Environment Variables

Configured in [`src/main/resources/application.yml`](src/main/resources/application.yml) and bound to `ReportingProperties` (`@ConfigurationProperties(prefix = "corp.reporting")`):

| Property | Env Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `server.port` | — | `8086` | HTTP server port |
| `spring.datasource.url` | `DB_URL` | `jdbc:postgresql://localhost:5432/corp_bank` | PostgreSQL JDBC URL (multi-schema access) |
| `spring.datasource.username` | `DB_USERNAME` | `reporting_user` | Read-only PostgreSQL role |
| `spring.datasource.password` | `DB_PASSWORD` | `R3p0rt_Read2026!` | DB password |
| `spring.datasource.hikari.maximum-pool-size` | — | `10` | HikariCP pool size |
| `spring.datasource.hikari.read-only` | — | `true` | Enforces read-only JDBC connections |
| `spring.datasource.hikari.connection-timeout` | — | `5000` | Connection timeout (ms) |
| `corp.reporting.fetch-size` | — | `500` | JDBC cursor fetch size (`500` if `<= 0`) |
| `corp.reporting.sxssf-row-access-window` | — | `100` | `SXSSFWorkbook` in-memory row window (`100` if `<= 0`) |
| `corp.reporting.sla-max-total-cycle-days` | — | `5.0` | SLA threshold for total deal cycle in days (`5.0` if `<= 0`) |
| `corp.reporting.sla-max-docs-stage-hours` | — | `48.0` | SLA threshold for `DOCS_PENDING` stage in hours (`48.0` if `<= 0`) |
| `corp.security.mock-headers-enabled` | — | `false` | Enables `LocalMockHeaderAuthenticationFilter` outside `prod` |
| `corp.security.jwt-hmac-secret` | `JWT_HMAC_SECRET` | `""` | HS256 secret (>=32 bytes) for JWT verification |
| `management.endpoints.web.exposure.include` | — | `health,info,metrics,prometheus` | Exposed Actuator endpoints |

---

## Security, RBAC & Manager Scoping

Configured in `com.corpbank.reporting.security.SecurityConfig` via `CorpBankHttpSecurityConfigurer`:

- **Auth Modes:** Bearer HS256 JWT by default; `LocalMockHeaderAuthenticationFilter` (`X-User-Role`, `X-User-Tab`) only active under `local-mock-auth` or `corp.security.mock-headers-enabled=true` (strictly forbidden when `prod` profile is active).
- **Route Access:**
  - `/actuator/health`, `/actuator/health/**` -> `permitAll()` (details hidden unless authorized)
  - `/actuator/**` -> `ROLE_MONITORING`, `ROLE_ADMIN`
  - `/api/v1/**` -> `ROLE_MANAGER`, `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`, `ROLE_AUDITOR`, `ROLE_SYSTEM`
- **Endpoint & Data Scoping (`ReportingController`):**
  - `GET /api/v1/reports/audit`: requires `@PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")` (`403` for `ANALYST`/`MANAGER`).
  - `GET /api/v1/reports/deals/export` & `GET /api/v1/reports/funnel`:
    - If `principal.isManager()`: requires non-blank `principal.tabNumber()`; rejects requests specifying a different `managerTabNumber` query param with `403 Forbidden`, and always forces the SQL filter to `principal.tabNumber()`.
    - Non-manager roles (`ANALYST`, `UNDERWRITER`, `ADMIN`, `AUDITOR`, `SYSTEM`) can query globally or pass an optional `managerTabNumber` filter.

---

## Data Access, SLA Math & Streaming Export

### Cross-Schema Read-Only SQL (`ReportingService`)
Queries read-only tables across two PostgreSQL schemas (granted in [`../docker/postgres/init-schemas.sql`](../docker/postgres/init-schemas.sql)):
- `deals.deals`, `deals.deal_status_history`
- `client_profile.clients`, `client_profile.legal_entities`, `client_profile.individual_entrepreneurs`

*(Note: Export audit records are stored in an in-memory `ConcurrentLinkedDeque<ExportAuditEntry>` capped at 100 entries and logged to `EXPORT_AUDIT`, rather than persisted to the `audit` schema.)*

### Stage Durations & SLA Calculations
- Uses a SQL CTE (`STAGE_DURATIONS_CTE`) with `LEAD(h.changed_at) OVER (PARTITION BY h.deal_id ORDER BY h.changed_at ASC, h.history_id ASC)` over `deals.deal_status_history` to compute:
  - `docs_stage_hours`: total hours spent in `to_status = 'DOCS_PENDING'`
  - `underwriting_hours`: total hours spent in `to_status = 'UNDERWRITING'`
- Total cycle days: `EXTRACT(EPOCH FROM (CASE WHEN d.status IN ('CLOSED_WON', 'REJECTED') THEN d.updated_at ELSE NOW() END - d.created_at)) / 86400.0`.
- **SLA Breach Criterion:** `total_cycle_days > 5.0` (`slaMaxTotalCycleDays`) **OR** `docs_stage_hours > 48.0` (`slaMaxDocsStageHours`).

### Excel Workbook Format (`Deals Report` Sheet)
Streamed via `SXSSFWorkbook(100)` with `compressTempFiles=true`, bold header row (`row 0`), and 15 columns (numeric metrics rounded `HALF_UP` to 2 decimals):

| Col | Header | Source / Formatting |
| :--- | :--- | :--- |
| `0` | `Deal ID` | `deal_id` UUID string |
| `1` | `Created At` | ISO-8601 UTC timestamp |
| `2` | `Status` | `DealStatus` |
| `3` | `Product Type` | `ProductType` |
| `4` | `Requested Amount` | Numeric `double` |
| `5` | `Approved Amount` | Numeric `double` (empty string if `null`) |
| `6` | `Entity Type` | `LEGAL_ENTITY` or `IE` |
| `7` | `INN (Masked)` | `PiiMaskingUtils.maskInn(inn)` (e.g., `7707******`) |
| `8` | `Client Name` | `short_name` / `full_name` for LE, or `last first middle` for IE |
| `9` | `KPP (or '-')` | Legal entity `kpp` or `"-"` |
| `10` | `Manager Tab` | `manager_tab_number` |
| `11` | `Docs Stage Hours` | Rounded to 2 decimal places |
| `12` | `Underwriting Hours` | Rounded to 2 decimal places |
| `13` | `Total Cycle Days` | Rounded to 2 decimal places |
| `14` | `SLA Breached (YES/NO)` | `"YES"` or `"NO"` |

---

## REST API Reference

Base path: `/api/v1/reports`

### 1. Streaming Excel Export — `GET /api/v1/reports/deals/export`
- **Optional Query Params:** `status` (`DealStatus`), `productType` (`ProductType`), `managerTabNumber` (`String`)
- **Response (`200 OK`):**
  - `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`
  - `Content-Disposition: attachment; filename="deals-report.xlsx"`

```bash
curl -s -H "X-User-Role: ROLE_ANALYST" -H "X-User-Tab: ANL001" \
  "http://localhost:8086/api/v1/reports/deals/export?status=CLOSED_WON" \
  -o deals-report.xlsx
```

### 2. Funnel SLA Analytics — `GET /api/v1/reports/funnel`
- **Optional Query Param:** `managerTabNumber` (`String`)
- **Response (`200 OK`, `FunnelReportResponse`):**
  ```json
  {
    "totalDeals": 5000,
    "countsByStatus": {
      "CLOSED_WON": 2500,
      "DOCS_PENDING": 1000,
      "UNDERWRITING": 1500
    },
    "avgDocsStageHours": 31.2,
    "avgUnderwritingHours": 27.6,
    "avgTotalCycleDays": 2.45,
    "slaBreachedCount": 1000,
    "generatedAt": "2026-12-02T18:00:00Z"
  }
  ```

### 3. Recent Export Audit Log — `GET /api/v1/reports/audit`
- **Roles:** `ROLE_ADMIN`, `ROLE_AUDITOR`
- **Response (`200 OK`):** `List<ExportAuditEntry>` (`actor`, `role`, `rowsExported`, `statusFilter`, `productTypeFilter`, `exportedAt`).

---

## Error Handling

`ReportingExceptionHandler` returns `ApiErrorResponse`:

| Exception | HTTP Status | Reason |
| :--- | :--- | :--- |
| `MethodArgumentTypeMismatchException`, `IllegalArgumentException` | `400 Bad Request` | Invalid enum/query parameter values |
| `AccessDeniedException`, `AuthorizationDeniedException` | `403 Forbidden` | Manager attempting cross-manager scope or non-auditor/admin querying `/audit` |

---

## Logging & PII Masking

[`src/main/resources/logback-spring.xml`](src/main/resources/logback-spring.xml) includes `logback-common.xml` from `common-lib` (`%maskPii(...)`), and Excel exports mask client INNs using `PiiMaskingUtils.maskInn`.

---

## Build, Run & Docker

```bash
# Build module
./mvnw -pl reporting-export-service -am package -DskipTests -B

# Run integration tests (requires Docker for PostgreSQL Testcontainer)
./mvnw -pl reporting-export-service test -B

# Run locally with mock headers
./mvnw -pl reporting-export-service spring-boot:run -Dspring-boot.run.profiles=local-mock-auth
```

- **Docker (`Dockerfile`):** Multi-stage build with `eclipse-temurin:17-jdk-alpine` & `eclipse-temurin:17-jre-alpine`, runs as `appuser`, exposes `8086`.
- **Docker Compose (`../docker-compose.yml`):** Container `corp-reporting-export`, depends on `corp-postgres`, `client-profile-service`, and `deal-application-service` (ensuring Liquibase schemas `client_profile` and `deals` exist before queries run).

---

## Test Suite

| Test Class | Type | Coverage |
| :--- | :--- | :--- |
| [`ReportingExportIntegrationTest`](src/test/java/com/corpbank/reporting/ReportingExportIntegrationTest.java) | Integration (Testcontainers PostgreSQL + `init-reporting-test-schema.sql`) | Seeds 5,000 deals as `reporting_user`, verifies streaming `.xlsx` output, INN masking, KPP/SLA cells, `/audit` RBAC, manager IDOR scoping (`403`), and `/funnel` SLA math |
| [`ReportingSecurityJwtIntegrationTest`](src/test/java/com/corpbank/reporting/ReportingSecurityJwtIntegrationTest.java) | Integration (Testcontainers PostgreSQL) | Rejects unsigned mock headers (`401`), enforces HS256 JWT manager scoping & auditor access, verifies Actuator health/metrics lockdown |
