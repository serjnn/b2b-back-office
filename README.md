# Corporate Banking Operations Platform (B2B Back-Office)

Production-grade microservices platform simulating the internal B2B operations and CRM system of a corporate bank, running locally via Docker Compose.

## Architecture & Port Map

| Service | Port | Persistence / Messaging | Responsibility |
| :--- | :--- | :--- | :--- |
| `client-profile-service` | `8081` | PostgreSQL (`client_profile`), Redis | Legal Entity (`LEGAL_ENTITY`) & Individual Entrepreneur (`IE`) master cards, Redis cache-aside, MDM fallback, RBAC/IDOR guard, keyset pagination |
| `deal-application-service` | `8082` | PostgreSQL (`deals`), Kafka | Deal lifecycle FSM, optimistic locking (`@Version`), Transactional Outbox (`FOR UPDATE SKIP LOCKED`), Saga compensation rollback |
| `document-vault-service` | `8083` | MongoDB (`document_vault`), MinIO, Kafka | Polymorphic checklists, MinIO S3 storage, SHA-256 checksums, CryptoPro EDS verification, document versioning & revocation |
| `integration-gateway-service` | `8084` | PostgreSQL (`audit`), Redis, Kafka | Manual-ack Kafka verification, Redis `SETNX` idempotency (72h) & external cache (24h), parallel bounded executor, Resilience4j fallbacks |
| `external-mocks-service` | `8085` | Kafka | Deterministic mocks for MDM, FNS/EGRUL, SPARK, BKI, Anti-Fraud (with delay/error simulation), CryptoPro EDS, and ABS consumer |
| `reporting-export-service` | `8086` | PostgreSQL (`reporting_user` read-only) | Streaming Excel export (`SXSSFWorkbook(100)` + JDBC `fetchSize=500`) and funnel SLA analytics |

### Infrastructure Containers (`docker-compose.yml`)
- **PostgreSQL 16** (`corp-postgres`, port `${POSTGRES_HOST_PORT:-5432}` -> `5432`): Single instance with isolated schemas (`client_profile`, `deals`, `audit`) and least-privilege users (`profile_user`, `deals_user`, `audit_user`, read-only `reporting_user`).
- **MongoDB 7** (`corp-mongo`, port `27017`): Stores polymorphic `dossiers` with nested document slots and immutable version history.
- **Redis 7.4** (`corp-redis`, port `6379`): Client card cache, `SETNX` idempotency locks, and external verification caches.
- **Apache Kafka 3.8 (KRaft)** (`corp-kafka`, port `9092`): Event bus (`corp.deals.events`, `corp.documents.events`, `corp.verification.results`, `corp.deals.closed`, plus `.DLT` dead-letter topics, 6 partitions each).
- **MinIO (S3)** (`corp-minio`, ports `9000` API / `9001` Console): Binary document storage in bucket `corp-dossiers` (audit-retained on revocation).

## Key Engineering Safeguards

- **Zero Lombok & Java Records:** All DTOs, Kafka event contracts, and `@ConfigurationProperties` bindings are immutable Java `record` types; entities use explicit getters/setters and safe `equals`/`hashCode`.
- **Strict Transaction Boundaries:** Synchronous Feign HTTP calls, MinIO S3 uploads, and blocking Kafka `.get()` calls execute strictly outside `@Transactional`.
- **PII & Banking Secrecy (152-FZ):** Kafka partition keys use `HMAC-SHA256(inn, pepper)` instead of raw INN; `common-lib` `PiiMaskingConverter` redacts INNs, passport numbers, and beneficiary/director names in logs; Excel exports mask INNs (`7707******`).
- **Cursor-Based Pagination:** List endpoints (`clients`, `deals`) use keyset `(createdAt, id)` Base64 cursors with zero `OFFSET`.
- **Fault Tolerance:** `integration-gateway-service` wraps FNS, SPARK, BKI, and Anti-Fraud calls in Resilience4j `@CircuitBreaker` (outermost) + `@TimeLimiter` + `@Bulkhead`, converting failures/timeouts into `DEGRADED_FALLBACK` -> `MANUAL_REVIEW` without caching degraded states.

## Quick Start

### 1. Start Full Stack
If port `5432` is unused on your host:
```bash
docker compose up -d --build
```
If a local PostgreSQL already occupies port `5432`, map the container to `5433`:
```bash
POSTGRES_HOST_PORT=5433 docker compose up -d --build
```
(In PowerShell: `$env:POSTGRES_HOST_PORT="5433"; docker compose up -d --build`)

### 2. Run Full Test Suite (Unit + Testcontainers)
```bash
./mvnw test -B
```

### 3. Run End-to-End Verification (Scenarios A, B, C + Reporting)
```bash
./e2e-verify.sh
```

## API Walkthrough (`curl` Examples)

All `/api/v1/**` endpoints expect mock RBAC headers (`X-User-Role` and `X-User-Tab`).

### 1. Create a Legal Entity Client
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

### 2. Create a Deal Application
```bash
curl -s -X POST http://localhost:8082/api/v1/deals \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d '{
    "clientId": "<CLIENT_ID>",
    "productType": "CREDIT_LINE",
    "requestedAmount": 25000000.00,
    "currency": "RUB",
    "termMonths": 24
  }'
```

### 3. Upload Required Dossier Documents (`LEGAL_ENTITY` + `CREDIT_LINE`)
```bash
for DOC_TYPE in CHARTER BALANCE_SHEET DIRECTOR_PASSPORT; do
  curl -s -X POST "http://localhost:8083/api/v1/dossiers/<DEAL_ID>/documents" \
    -H "X-User-Role: ROLE_MANAGER" \
    -H "X-User-Tab: MGR001" \
    -F "docType=${DOC_TYPE}" \
    -F "file=@./sample.pdf;type=application/pdf" \
    -F "signatureBase64=VEVTVF9TSUdOQVRVUkU=" \
    -F "signerInn=7710123456"
done
```

### 4. Inspect Automated Verification Audit & Close Deal
```bash
curl -s -H "X-User-Role: ROLE_ANALYST" \
  http://localhost:8084/api/v1/verifications/<DEAL_ID>

curl -s -X PATCH "http://localhost:8082/api/v1/deals/<DEAL_ID>/status" \
  -H "Content-Type: application/json" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -d '{
    "targetStatus": "CLOSED_WON",
    "expectedVersion": 2,
    "approvedAmount": 25000000.00,
    "comment": "Signed and closed"
  }'

curl -s http://localhost:8085/mock/abs/received-deals
```

### 5. Revoke a Document (Saga Compensation Rollback)
```bash
curl -s -X DELETE "http://localhost:8083/api/v1/dossiers/<DEAL_ID>/documents/CHARTER?reason=Expired+charter" \
  -H "X-User-Role: ROLE_ANALYST" \
  -H "X-User-Tab: ANL001"
```

### 6. Download Streaming Excel Report & Funnel SLA Analytics
```bash
curl -s -H "X-User-Role: ROLE_ANALYST" -H "X-User-Tab: ANL001" \
  http://localhost:8086/api/v1/reports/deals/export -o deals-report.xlsx

curl -s -H "X-User-Role: ROLE_ANALYST" \
  http://localhost:8086/api/v1/reports/funnel
```
