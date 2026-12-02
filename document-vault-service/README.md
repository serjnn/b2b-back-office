# Document Vault Service

Manages polymorphic corporate deal document checklists, binary PDF storage in MinIO (S3), SHA-256 integrity hashing, CryptoPro EDS detached signature verification, immutable document versioning, and Saga revocation events for the B2B Corporate Banking Operations Platform (`corpbank`). Runs on port **`8083`**.

---

## Table of Contents

- [Responsibilities & Architecture](#responsibilities--architecture)
- [Tech Stack & Dependencies](#tech-stack--dependencies)
- [Configuration, Checklists & Environment Variables](#configuration-checklists--environment-variables)
- [Security, RBAC & IDOR](#security-rbac--idor)
- [Domain Model & MongoDB Persistence](#domain-model--mongodb-persistence)
- [MinIO S3 Storage & Audit Retention](#minio-s3-storage--audit-retention)
- [CryptoPro EDS & Kafka Integration](#cryptopro-eds--kafka-integration)
- [REST API Reference](#rest-api-reference)
- [Error Handling](#error-handling)
- [Logging & PII Masking](#logging--pii-masking)
- [Build, Run & Docker](#build-run--docker)
- [Test Suite](#test-suite)

---

## Responsibilities & Architecture

- **Polymorphic Checklists:** Automatically initializes a `Dossier` document in MongoDB upon receiving `DealCreatedEvent` with required slots tailored to `(EntityType, ProductType)`.
- **Verified PDF Upload:** Validates `%PDF-` magic bytes, computes SHA-256, verifies detached EDS signature via `CryptoProFeignClient` (`external-mocks-service`), uploads binary to MinIO (`corp-dossiers`), and updates MongoDB with optimistic locking retries — keeping all HTTP/S3/Kafka I/O outside database locks.
- **TOCTOU Swap Protection:** If a required document is replaced while the dossier is already `READY`, bumps `verificationCycleId` and emits both `DossierInvalidatedEvent` and `DossierReadyEvent` so downstream verification/deals re-run on the new cycle.
- **Audit-Retained Revocation (Saga):** Analysts/Underwriters/Admins can revoke a document slot, preserving the binary in MinIO, marking the version `REVOKED`, setting the dossier to `INCOMPLETE`, bumping `verificationCycleId`, and publishing `DossierInvalidatedEvent` to trigger Saga rollback in `deal-application-service`.

```mermaid
flowchart LR
  K1[(Kafka: corp.deals.events\ncorp.deals.closed)] -->|"DealCreatedEvent /\nDealStatusChangedEvent / DealClosedEvent"| DVC[Kafka Consumers]
  DVC --> MDB[(MongoDB:\ndossiers)]
  Client([API Client]) -->|"POST /documents\n(PDF + signature)"| DVS[DocumentVaultService]
  DVS -->|"1. Verify signature\n(Outside DB lock)"| CP[CryptoPro Mock :8085]
  DVS -->|"2. PutObject\n(YYYY/MM/dealId/doc_vN.pdf)"| S3[(MinIO S3:\ncorp-dossiers)]
  DVS -->|"3. Save w/ @Version retry"| MDB
  DVS -->|"4. Publish DossierReady /\nDossierInvalidated"| K2[(Kafka: corp.documents.events)]
```

---

## Tech Stack & Dependencies

- **Maven coordinates:** `com.corpbank:document-vault-service:1.0.0-SNAPSHOT` (parent: `com.corpbank:b2b-office-platform:1.0.0-SNAPSHOT`, Spring Boot `3.3.4`, Java `17`)
- **Entry point:** `com.corpbank.document.DocumentVaultApplication` (`@SpringBootApplication`, `@EnableFeignClients`, `@ConfigurationPropertiesScan`)
- **Dependencies (`document-vault-service/pom.xml`):**
  - `com.corpbank:common-lib`
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-data-mongodb`
  - `org.springframework.boot:spring-boot-starter-security`
  - `org.springframework.boot:spring-boot-starter-oauth2-resource-server`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `org.springframework.boot:spring-boot-starter-actuator`
  - `org.springframework.cloud:spring-cloud-starter-openfeign`
  - `org.springframework.kafka:spring-kafka`
  - `io.minio:minio` (`8.5.12`)
  - Test scope: `spring-boot-starter-test`, `spring-security-test`, `spring-kafka-test`, `testcontainers` (`junit-jupiter`, `mongodb`, `kafka`), `spring-cloud-contract-wiremock`

---

## Configuration, Checklists & Environment Variables

Configured in [`src/main/resources/application.yml`](src/main/resources/application.yml) and bound to `DossierProperties` (`@ConfigurationProperties(prefix = "corp.dossier")`):

| Property | Env Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `server.port` | — | `8083` | HTTP server port |
| `spring.servlet.multipart.max-file-size` | — | `25MB` | Max uploaded PDF size |
| `spring.servlet.multipart.max-request-size` | — | `30MB` | Max multipart request size |
| `spring.data.mongodb.uri` | `MONGO_URI` | `mongodb://vault_admin:V%40ultM0ngo_2026%21@localhost:27017/document_vault?authSource=admin` | MongoDB URI (`uuid-representation: standard`, `auto-index-creation: true`) |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `spring.kafka.consumer.group-id` | — | `document-vault-service` | Consumer group (`document-vault-service-closed` for `corp.deals.closed`) |
| `spring.kafka.listener.ack-mode` | — | `record` | Per-record ack (`enable-auto-commit: false`) |
| `corp.dossier.cryptopro-base-url` | `CRYPTOPRO_BASE_URL` | `http://localhost:8085` | CryptoPro EDS verification base URL |
| `corp.dossier.minio-endpoint` | `MINIO_ENDPOINT` | `http://localhost:9000` | MinIO S3 endpoint |
| `corp.dossier.minio-access-key` | `MINIO_ACCESS_KEY` | `minio_corp_admin` | MinIO access key |
| `corp.dossier.minio-secret-key` | `MINIO_SECRET_KEY` | `M1nI0_S3cr3t2026!` | MinIO secret key |
| `corp.dossier.minio-bucket` | `MINIO_BUCKET` | `corp-dossiers` | Target MinIO bucket (auto-created lazily if missing) |
| `corp.security.mock-headers-enabled` | — | `false` | Enables `LocalMockHeaderAuthenticationFilter` outside `prod` |
| `corp.security.jwt-hmac-secret` | `JWT_HMAC_SECRET` | `""` | HS256 secret (>=32 bytes) for JWT verification |
| `spring.cloud.openfeign.client.config.cryptopro-client.connect-timeout` | — | `2000` | Feign connect timeout (ms) |
| `spring.cloud.openfeign.client.config.cryptopro-client.read-timeout` | — | `5000` | Feign read timeout (ms) |
| `management.endpoints.web.exposure.include` | — | `health,info,metrics,prometheus` | Exposed Actuator endpoints |

### Polymorphic Required Document Checklists (`corp.dossier.checklists`)

| Entity Type | Product Type | Required `docType` Slots |
| :--- | :--- | :--- |
| `LEGAL_ENTITY` | `CREDIT_LINE` | `CHARTER`, `BALANCE_SHEET`, `DIRECTOR_PASSPORT` |
| `LEGAL_ENTITY` | `OVERDRAFT` | `CHARTER`, `BALANCE_SHEET`, `DIRECTOR_PASSPORT` |
| `LEGAL_ENTITY` | `BANK_GUARANTEE` | `CHARTER`, `BALANCE_SHEET`, `CONTRACT_COPY` |
| `LEGAL_ENTITY` | `RKO` | `CHARTER`, `DIRECTOR_PASSPORT` |
| `IE` | `CREDIT_LINE` | `IE_PASSPORT`, `EGRIP_EXTRACT`, `TAX_DECLARATION` |
| `IE` | `OVERDRAFT` | `IE_PASSPORT`, `EGRIP_EXTRACT`, `TAX_DECLARATION` |
| `IE` | `BANK_GUARANTEE` | `IE_PASSPORT`, `EGRIP_EXTRACT`, `CONTRACT_COPY` |
| `IE` | `RKO` | `IE_PASSPORT`, `EGRIP_EXTRACT` |

**Optional Allowed `docType`s (`DossierProperties.KNOWN_OPTIONAL_DOC_TYPES`):** `POWER_OF_ATTORNEY`, `ADDITIONAL_AGREEMENT`, `FINANCIAL_STATEMENT`, `TAX_CERTIFICATE`, `GUARANTEE_LETTER` (plus all checklist doc types). Unrecognized `docType` values are rejected with `400 Bad Request`.

---

## Security, RBAC & IDOR

Configured in `com.corpbank.document.security.SecurityConfig` via `CorpBankHttpSecurityConfigurer`:

- **Auth Modes:** Bearer HS256 JWT by default; `LocalMockHeaderAuthenticationFilter` (`X-User-Role`, `X-User-Tab`) only active under `local-mock-auth` or `corp.security.mock-headers-enabled=true` (forbidden in `prod`).
- **Route Access:**
  - `/actuator/health`, `/actuator/health/**` -> `permitAll()`
  - `/actuator/**` -> `ROLE_MONITORING`, `ROLE_ADMIN`
  - `/api/v1/**` -> `ROLE_MANAGER`, `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`, `ROLE_SYSTEM`
- **Method & Domain Guards:**
  - **IDOR Ownership (`enforceAccess`):** A `ROLE_MANAGER` can only access dossiers whose `managerTabNumber` matches `principal.tabNumber()` (`403 Forbidden` otherwise).
  - **Revocation RBAC:** `DELETE /api/v1/dossiers/{dealId}/documents/{docType}` requires `@PreAuthorize("hasAnyRole('ANALYST', 'UNDERWRITER', 'ADMIN')")` (`403` for `ROLE_MANAGER`).
  - **Historical/Revoked Version Download Restriction:** Managers (`principal.isManager()`) cannot pass `?version=N` on `GET .../documents/{docType}` (`403 Forbidden`); analysts/underwriters/admins may download any specific version (`VALIDATED`, `SUPERSEDED`, or `REVOKED`).
  - **Terminal Deal Lock (`enforceMutableDeal`):** Questionnaire updates, uploads, and revocations fail with `409 Conflict` once `dealStatus` is `CLOSED_WON` or `REJECTED`.

---

## Domain Model & MongoDB Persistence

- **Collection:** `dossiers` (`com.corpbank.document.domain.Dossier`), managed by `DossierRepository`.
- **Indexes & Locking:** `@Id UUID dossierId`, `@Indexed(unique = true) UUID dealId`, `@Version Long version` (optimistic locking with up to 3 automatic retries on concurrent upload).
- **Document Structure:**
  - `Dossier`: `dossierId`, `dealId`, `clientId`, `innHash`, `entityType`, `productType`, `verificationCycleId`, `dossierStatus` (`INCOMPLETE` | `READY`), `managerTabNumber`, `dealStatus` (defaults to `DOCS_PENDING`), `questionnaire` (`Map<String, Object>`), `documents` (`List<DocumentSlot>`), `createdAt`, `updatedAt`, `version`.
  - `DocumentSlot`: `(String docType, boolean required, DocumentSlotStatus currentStatus, List<DocumentVersion> versions)` where `DocumentSlotStatus` is `MISSING | VALIDATED | REVOKED`.
  - `DocumentVersion`: `(int version, String objectKey, String sha256, String originalFilename, long sizeBytes, String certificateThumbprint, DocumentVersionStatus status, Instant uploadedAt, Instant revokedAt)` where `DocumentVersionStatus` is `VALIDATED | SUPERSEDED | REVOKED`.
- **Versioning Lifecycle:**
  - Uploading a new file to an existing slot marks prior `VALIDATED` versions as `SUPERSEDED` (preserving `REVOKED` history) and appends the new `VALIDATED` version.
  - When all `required == true` slots are `VALIDATED`, `dossierStatus` becomes `READY`.
  - Revoking a slot marks its `VALIDATED` version(s) `REVOKED`, sets slot status to `REVOKED`, forces `dossierStatus = INCOMPLETE`, and increments `verificationCycleId`.

---

## MinIO S3 Storage & Audit Retention

Managed by `MinioConfig` and `MinioStorageService`:

- **Bucket:** `corp.dossier.minio-bucket` (default `corp-dossiers`), verified/created lazily with double-checked locking.
- **Object Key Format:** `<YYYY>/<MM>/<dealId>/<DOC_TYPE>_v<version>.pdf` in UTC (e.g., `2026/12/<dealId>/CHARTER_v1.pdf`).
- **Integrity & Validation:** Uploads must be non-empty and begin with the 5-byte PDF magic header `%PDF-`; SHA-256 hex digest is computed prior to CryptoPro verification and MinIO upload.
- **Audit Retention:** `MinioStorageService` provides no delete operation — revoked binaries remain in MinIO permanently for compliance audit and historical `?version=N` inspection by analysts/auditors.

---

## CryptoPro EDS & Kafka Integration

### CryptoPro EDS (`CryptoProFeignClient`)
- Calls `POST ${corp.dossier.cryptopro-base-url}/mock/cryptopro/verify` with `CryptoProVerifyRequest(documentSha256, signatureBase64, signerInn)`.
- `FeignException` maps to `502 Bad Gateway` (`ExternalCryptoProException`); `valid == false` throws `400 Bad Request` (`InvalidDigitalSignatureException`) before MinIO upload or MongoDB mutation.

### Kafka Consumers & Producers (`KafkaErrorHandlerConfig`)
- **Error Handler:** `DefaultErrorHandler` with `FixedBackOff(500L, 2L)` (3 attempts total) and `DeadLetterPublishingRecoverer` sending failed messages to `<topic>.DLT` on the same partition.
- **Consumed Topics:**
  - `corp.deals.events` (`DealCreatedKafkaConsumer`, group `document-vault-service`):
    - `DealCreatedEvent`: idempotently initializes `Dossier` (`findByDealId` + `insert` catching `DuplicateKeyException`).
    - `DealStatusChangedEvent`: syncs `dealStatus` on `Dossier` (with optimistic lock retries).
  - `corp.deals.closed` (`DealClosedKafkaConsumer`, group `document-vault-service-closed`):
    - `DealClosedEvent`: sets `dealStatus = CLOSED_WON` to lock the dossier against further mutations.
- **Produced Topic (`corp.documents.events`, keyed by `innHash`, `acks=all`, `enable.idempotence=true`, 5s `.get()` timeout):**
  - `DossierReadyEvent`: published when dossier transitions to `READY`, or after `DossierInvalidatedEvent` on a TOCTOU swap while `READY`.
  - `DossierInvalidatedEvent`: published on document revocation (`DELETE .../documents/{docType}`) and on TOCTOU replacement of a required document while `READY`.

---

## REST API Reference

Base path: `/api/v1/dossiers`

### 1. Get Dossier — `GET /api/v1/dossiers/{dealId}`
- **Response (`200 OK`):** `DossierResponse` (metadata, `dossierStatus`, `verificationCycleId`, `dealStatus`, `questionnaire`, `documents[]` with slot/version history).

### 2. Update Questionnaire — `PUT /api/v1/dossiers/{dealId}/questionnaire`
- **Request Body (`QuestionnaireUpdateRequest`):**
  ```json
  {
    "questionnaire": {
      "annualRevenueRub": 450000000,
      "beneficiariesCount": 2
    }
  }
  ```
  (`questionnaire` must be non-empty `@NotEmpty`).
- **Response (`200 OK`):** Updated `DossierResponse`.

### 3. Upload & Verify Document — `POST /api/v1/dossiers/{dealId}/documents`
- **Content-Type:** `multipart/form-data`
- **Form Fields:**
  - `docType` (`String`, `@NotBlank`, `^[A-Za-z0-9_]{2,64}$`, must be allowed checklist/optional type)
  - `file` (`MultipartFile`, non-empty PDF starting with `%PDF-`, max 25 MB)
  - `signatureBase64` (`String`, `@NotBlank`)
  - `signerInn` (`String`, `@NotBlank`, `@ValidInn` — FNS mod-11 checksum validated)
- **Response (`201 Created`):** Updated `DossierResponse`.

```bash
curl -s -X POST "http://localhost:8083/api/v1/dossiers/<DEAL_ID>/documents" \
  -H "X-User-Role: ROLE_MANAGER" \
  -H "X-User-Tab: MGR001" \
  -F "docType=CHARTER" \
  -F "file=@./sample.pdf;type=application/pdf" \
  -F "signatureBase64=VEVTVF9TSUdOQVRVUkU=" \
  -F "signerInn=7710123456"
```

### 4. Revoke Document (Saga Trigger) — `DELETE /api/v1/dossiers/{dealId}/documents/{docType}`
- **Roles:** `ROLE_ANALYST`, `ROLE_UNDERWRITER`, `ROLE_ADMIN`
- **Query Param:** `reason` (optional; defaults to `"Document revoked by operator"`)
- **Response (`200 OK`):** Updated `DossierResponse` (`dossierStatus = INCOMPLETE`, `verificationCycleId` incremented).

```bash
curl -s -X DELETE "http://localhost:8083/api/v1/dossiers/<DEAL_ID>/documents/CHARTER?reason=Expired+charter" \
  -H "X-User-Role: ROLE_ANALYST" \
  -H "X-User-Tab: ANL001"
```

### 5. Download Document — `GET /api/v1/dossiers/{dealId}/documents/{docType}`
- **Query Param:** `version` (`Integer`, optional; forbidden for `ROLE_MANAGER` with `403`). Without `version`, downloads the latest `VALIDATED` version (`409` if revoked/missing).
- **Response (`200 OK`):** `Content-Type: application/pdf`, `Content-Disposition: attachment; filename="<DOC_TYPE>.pdf"`.

---

## Error Handling

`DocumentVaultExceptionHandler` returns `ApiErrorResponse`:

| Exception | HTTP Status | Reason |
| :--- | :--- | :--- |
| `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` | `400 Bad Request` | `VALIDATION_FAILED` (`errors[]`) |
| `InvalidDigitalSignatureException`, `IllegalArgumentException`, `HttpMessageNotReadableException`, missing param/part | `400 Bad Request` | Invalid CryptoPro EDS signature, non-PDF file, unsupported `docType`, invalid INN |
| `AccessDeniedException`, `AuthorizationDeniedException` | `403 Forbidden` | IDOR violation, manager attempting revocation or `?version=` download |
| `DossierNotFoundException` | `404 Not Found` | Dossier for `dealId` not found |
| `OptimisticLockingFailureException`, `IllegalStateException` | `409 Conflict` | Terminal deal lock, revoking/downloading unvalidated slot, optimistic lock retries exhausted, or Kafka publish failure |
| `ExternalCryptoProException` | `502 Bad Gateway` | CryptoPro Feign gateway failure |

---

## Logging & PII Masking

[`src/main/resources/logback-spring.xml`](src/main/resources/logback-spring.xml) includes `logback-common.xml` from `common-lib`, redacting INNs, passport numbers, and labeled person names from logs via `%maskPii(...)`.

---

## Build, Run & Docker

```bash
# Build module
./mvnw -pl document-vault-service -am package -DskipTests -B

# Run unit & Testcontainers integration tests (requires Docker)
./mvnw -pl document-vault-service test -B

# Run locally with mock headers
./mvnw -pl document-vault-service spring-boot:run -Dspring-boot.run.profiles=local-mock-auth
```

- **Docker (`Dockerfile`):** Multi-stage build with `eclipse-temurin:17-jdk-alpine` & `eclipse-temurin:17-jre-alpine`, runs as `appuser`, exposes `8083`.
- **Docker Compose (`../docker-compose.yml`):** Container `corp-document-vault`, depends on `corp-mongo`, `corp-minio`, `corp-minio-init`, `corp-kafka`, `corp-kafka-init`, and `external-mocks-service`.

---

## Test Suite

| Test Class | Type | Coverage |
| :--- | :--- | :--- |
| [`DossierChecklistAndDomainTest`](src/test/java/com/corpbank/document/domain/DossierChecklistAndDomainTest.java) | Unit | Checklist resolution & fallback, `INCOMPLETE -> READY`, optional docs, revocation & double-revoke error, re-upload, TOCTOU swap cycle bump, terminal status |
| [`DocumentVaultIntegrationTest`](src/test/java/com/corpbank/document/DocumentVaultIntegrationTest.java) | Integration (Testcontainers Mongo + Kafka + MinIO + WireMock) | YAML checklist binding, idempotent `DealCreatedEvent` init, CryptoPro validation, MinIO upload/download, `DossierReadyEvent`, IDOR (`403`), PDF magic bytes (`400`), TOCTOU swap, `?version=` download RBAC, revocation retention & Saga `DossierInvalidatedEvent`, terminal `DealClosedEvent` lock (`409`) |
| [`DocumentVaultSecurityJwtIntegrationTest`](src/test/java/com/corpbank/document/DocumentVaultSecurityJwtIntegrationTest.java) | Integration (Testcontainers Mongo) | Rejects unsigned mock headers (`401`), enforces HS256 JWT manager tab ownership (`200`/`403`), Actuator health/metrics lockdown |
