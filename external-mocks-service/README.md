# External Mocks Service

Deterministic external-system simulator and ABS (Core Banking) Kafka consumer for the B2B Corporate Banking Operations Platform (`corpbank`). Runs on port **`8085`** and provides local/Docker mocks for MDM, FNS/EGRUL, SPARK, BKI, Anti-Fraud, CryptoPro EDS, and ABS deal-closure ingestion.

---

## Table of Contents

- [Responsibilities](#responsibilities)
- [Tech Stack & Dependencies](#tech-stack--dependencies)
- [Configuration & Environment Variables](#configuration--environment-variables)
- [Security](#security)
- [Deterministic Mock Behavior & Rules](#deterministic-mock-behavior--rules)
- [Kafka Integration (`AbsDealsListener`)](#kafka-integration-absdealslistener)
- [REST API Reference](#rest-api-reference)
- [Error Handling](#error-handling)
- [Logging & PII Masking](#logging--pii-masking)
- [Build, Run & Docker](#build-run--docker)
- [Test Suite](#test-suite)

---

## Responsibilities

| Downstream Domain | Protocol | Consumers | Purpose |
| :--- | :--- | :--- | :--- |
| **MDM** | REST (`GET`) | `client-profile-service` | Returns synthetic Legal Entity or Individual Entrepreneur cards by INN, or `404` for unknown organizations. |
| **FNS / EGRUL** | REST (`GET`) | `integration-gateway-service` | Simulates taxpayer status, tax arrears, and bank account freeze checks. |
| **SPARK** | REST (`GET`) | `integration-gateway-service` | Simulates arbitration claims and corporate risk summary checks. |
| **BKI** | REST (`GET`) | `integration-gateway-service` | Simulates credit bureau score and overdue debt checks. |
| **Anti-Fraud** | REST (`POST`) | `integration-gateway-service` | Evaluates deal fraud risk score with optional latency and `500`/`503` failure injection to test Resilience4j fallbacks. |
| **CryptoPro EDS** | REST (`POST`) | `document-vault-service` | Verifies detached CMS/Base64 signatures against document SHA-256 digests. |
| **ABS** | Kafka Consumer + REST | `deal-application-service` (via Outbox), E2E tests | Consumes `DealClosedEvent` messages from `corp.deals.closed` into an in-memory store for inspection/reset. |

---

## Tech Stack & Dependencies

- **Maven coordinates:** `com.corpbank:external-mocks-service:1.0.0-SNAPSHOT` (parent: `com.corpbank:b2b-office-platform:1.0.0-SNAPSHOT`, Spring Boot `3.3.4`, Java `17`)
- **Application entry point:** `com.corpbank.mocks.ExternalMocksApplication`
- **Dependencies (`external-mocks-service/pom.xml`):**
  - `com.corpbank:common-lib` — shared domain enums (`EntityType`, `ProductType`, `CheckStatus`), `DealClosedEvent`, `KafkaTopics`, `ApiErrorResponse`, `TaxIdChecksums`, and Logback PII masking
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `org.springframework.boot:spring-boot-starter-actuator`
  - `org.springframework.kafka:spring-kafka`
  - Test scope: `spring-boot-starter-test`, `spring-kafka-test`

---

## Configuration & Environment Variables

Configured in [`src/main/resources/application.yml`](src/main/resources/application.yml):

| Property | Env Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `server.port` | — | `8085` | HTTP server port |
| `spring.application.name` | — | `external-mocks-service` | Service name |
| `spring.kafka.bootstrap-servers` | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` (Docker Compose sets `corp-kafka:29092`) | Kafka bootstrap servers |
| `spring.kafka.consumer.group-id` | — | `external-mocks-abs-group` | Consumer group for `corp.deals.closed` |
| `spring.kafka.consumer.auto-offset-reset` | — | `earliest` | Offset reset policy |
| `spring.kafka.consumer.properties.spring.json.trusted.packages` | — | `com.corpbank.common.event` | Trusted deserialization package |
| `spring.kafka.consumer.properties.spring.json.value.default.type` | — | `com.corpbank.common.event.DealClosedEvent` | Default payload type |
| `spring.kafka.consumer.properties.spring.json.use.type.headers` | — | `true` | Enables Spring Kafka type headers |
| `management.endpoints.web.exposure.include` | — | `health,info,metrics,prometheus` | Exposed Actuator endpoints |
| `management.endpoint.health.show-details` | — | `when_authorized` | Actuator health details visibility |
| `management.endpoint.health.probes.enabled` | — | `true` | Enables liveness/readiness probes |

---

## Security

`external-mocks-service` does **not** include `spring-boot-starter-security` or any authentication filters. All `/mock/**` endpoints and exposed Actuator endpoints (`/actuator/health`, `/actuator/info`, `/actuator/metrics`, `/actuator/prometheus`) are unauthenticated mock endpoints intended strictly for local development, integration testing, and Docker Compose simulation.

---

## Deterministic Mock Behavior & Rules

### 1. INN-Driven Rules (MDM, FNS, SPARK, BKI, Anti-Fraud)

| INN Pattern / Rule | Affected Endpoint | Deterministic Outcome |
| :--- | :--- | :--- |
| Ends with `0000` | `GET /mock/mdm/organizations/{inn}` | `404 Not Found` (`MockNotFoundException`) |
| 10 digits (not ending `0000`) | `GET /mock/mdm/organizations/{inn}` | `EntityType.LEGAL_ENTITY`, computed 13-digit OGRN (`TaxIdChecksums.computeOgrn13("102" + inn.substring(0, 9))`), `kpp = inn[0..4) + "01001"`, `fullName = "OOO Corporate Partner " + inn[6..]`, `shortName = "CorpPartner-" + inn[6..]`, `okvedMain = "62.01"`, `segment = "CORPORATE"` |
| 12 digits (not ending `0000`) | `GET /mock/mdm/organizations/{inn}` | `EntityType.IE`, computed 15-digit OGRNIP (`TaxIdChecksums.computeOgrnip15("318" + inn.substring(0, 11))`), `lastName = "Sokolov"`, `firstName = "Alexey"`, `middleName = "Petrovich-" + inn[8..]`, `birthDate = 1985-05-14`, `okvedMain = "47.91"`, `segment = "SME"` |
| Ends with `999` | MDM, FNS | MDM: `riskLevel = "HIGH"`; FNS: `status = STOP_FACTOR`, `active = false`, `hasTaxArrears = true`, `accountFrozen = true` |
| Ends with `555` | MDM, SPARK | MDM: `riskLevel = "MEDIUM"`; SPARK: `status = WARNING`, `activeArbitrationsCount = 4` |
| Ends with `777` | BKI | BKI: `status = WARNING`, `creditScore = 510`, `overdueDebt = true` |
| Ends with `666` OR `requestedAmount > 500000000` | Anti-Fraud | `status = STOP_FACTOR`, `riskScore = 95`, `reason = "Anti-Fraud stop factor triggered"` |
| Any other valid 10/12-digit INN | All | MDM: `riskLevel = "LOW"`; FNS: `OK` (`active=true`); SPARK: `OK` (`activeArbitrationsCount=0`); BKI: `OK` (`creditScore=845`); Anti-Fraud: `OK` (`riskScore=12`) |

### 2. Anti-Fraud Fault & Latency Injection

`POST /mock/antifraud/evaluate` accepts delay and error simulation via either HTTP headers or query parameters (headers take precedence):

- **Delay simulation:** `X-Simulate-Delay-Ms` header or `simulateDelayMs` query parameter. If `> 0`, sleeps `Math.min(delayMs, 30_000L)` ms before evaluating.
- **Error simulation:** `X-Simulate-Error` header or `simulateError` query parameter. When present, non-blank, and not `"false"` (case-insensitive), throws `SimulatedExternalFailureException`:
  - Value `"500"` returns HTTP `500 Internal Server Error`
  - Any other truthy value (e.g., `"true"`, `"503"`) returns HTTP `503 Service Unavailable`

### 3. CryptoPro EDS Signature Verification Rules

`POST /mock/cryptopro/verify` evaluates `signatureBase64.trim()` and always returns HTTP `200 OK` with a `CryptoProVerifyResponse`:

| Input `signatureBase64` | `valid` | Behavior |
| :--- | :--- | :--- |
| `"INVALID"` (case-insensitive) or starts with `"BAD_"` (case-insensitive) | `false` | `certificateThumbprint = null`, `signerSubject = "INN=" + signerInn`, `failureReason = "Detached CMS signature failed cryptographic check"` |
| Starts with `"SIG:"` | `true` iff equals `"SIG:" + documentSha256` | If matched: `certificateThumbprint = "SHA1-THUMB-" + sha256[0..min(8)]`, `signerSubject = "CN=CorpSigner, INN=" + signerInn`, `failureReason = null`. Otherwise `failureReason = "Signature hash mismatch against document SHA-256"` |
| Any other string | `true` if valid Base64, else `false` | Decodes with `Base64.getDecoder().decode(...)`. If valid: `certificateThumbprint = "CP-" + sha256[0..min(12)].toUpperCase()`, `signerSubject = "CN=CorpSigner, INN=" + signerInn`. If invalid Base64: `failureReason = "Malformed Base64 detached signature"` |

---

## Kafka Integration (`AbsDealsListener`)

- **Class:** `com.corpbank.mocks.kafka.AbsDealsListener`
- **Topic consumed:** `corp.deals.closed` (`KafkaTopics.DEALS_CLOSED`)
- **Consumer group:** `external-mocks-abs-group` (`${spring.kafka.consumer.group-id}`)
- **Payload:** `com.corpbank.common.event.DealClosedEvent` (`eventId`, `dealId`, `clientId`, `innHash`, `productType`, `approvedAmount`, `currency`, `termMonths`, `managerTabNumber`, `analystTabNumber`, `occurredAt`)
- **Storage:** Thread-safe in-memory `CopyOnWriteArrayList<DealClosedEvent>` (non-persistent; cleared on service restart or via `DELETE /mock/abs/received-deals`).

---

## REST API Reference

### MDM Mock (`MdmMockController`)

#### `GET /mock/mdm/organizations/{inn}`
Looks up a corporate client or IE in the simulated MDM registry.

- **Path parameter:** `inn` — must match `^(\d{10}|\d{12})$` (`400 Bad Request` otherwise).
- **Response (`200 OK`, `MdmOrganizationResponse`):**
  ```json
  {
    "inn": "7707083893",
    "entityType": "LEGAL_ENTITY",
    "ogrn": "1027707083898",
    "kpp": "770701001",
    "fullName": "OOO Corporate Partner 3893",
    "shortName": "CorpPartner-3893",
    "lastName": null,
    "firstName": null,
    "middleName": null,
    "birthDate": null,
    "okvedMain": "62.01",
    "segment": "CORPORATE",
    "riskLevel": "LOW"
  }
  ```

### Risk Mocks (`RiskMocksController`)

#### `GET /mock/fns/check/{inn}`
- **Path parameter:** `inn` — `^(\d{10}|\d{12})$`
- **Response (`200 OK`, `FnsCheckResponse`):** `inn`, `status` (`OK` | `STOP_FACTOR`), `active`, `hasTaxArrears`, `accountFrozen`, `details`.

#### `GET /mock/spark/{inn}`
- **Path parameter:** `inn` — `^(\d{10}|\d{12})$`
- **Response (`200 OK`, `SparkCheckResponse`):** `inn`, `status` (`OK` | `WARNING`), `activeArbitrationsCount`, `riskSummary`.

#### `GET /mock/bki/{inn}`
- **Path parameter:** `inn` — `^(\d{10}|\d{12})$`
- **Response (`200 OK`, `BkiCheckResponse`):** `inn`, `status` (`OK` | `WARNING`), `creditScore`, `overdueDebt`, `riskSummary`.

#### `POST /mock/antifraud/evaluate`
- **Optional headers:** `X-Simulate-Delay-Ms` (`Long`), `X-Simulate-Error` (`String`: `"500"`, `"true"`, `"503"`, `"false"`)
- **Optional query params:** `simulateDelayMs` (`Long`), `simulateError` (`String`)
- **Request body (`AntiFraudRequest`):**
  - `dealId` (`UUID`, `@NotNull`)
  - `innHash` (`String`, `@NotBlank`)
  - `inn` (`String`, optional)
  - `entityType` (`EntityType`, `@NotNull`)
  - `productType` (`ProductType`, `@NotNull`)
  - `requestedAmount` (`BigDecimal`, `@NotNull`, `@Positive`)
- **Response (`200 OK`, `AntiFraudResponse`):** `dealId`, `status` (`OK` | `STOP_FACTOR`), `riskScore` (`12` or `95`), `reason`.

```bash
# Normal evaluation
curl -s -X POST http://localhost:8085/mock/antifraud/evaluate \
  -H "Content-Type: application/json" \
  -d '{
    "dealId": "11111111-1111-1111-1111-111111111111",
    "innHash": "a1b2c3",
    "inn": "7707083893",
    "entityType": "LEGAL_ENTITY",
    "productType": "CREDIT_LINE",
    "requestedAmount": 10000000.00
  }'

# Simulate 503 failure for Resilience4j circuit breaker testing
curl -i -X POST http://localhost:8085/mock/antifraud/evaluate \
  -H "Content-Type: application/json" \
  -H "X-Simulate-Error: true" \
  -d '{
    "dealId": "11111111-1111-1111-1111-111111111111",
    "innHash": "a1b2c3",
    "entityType": "LEGAL_ENTITY",
    "productType": "CREDIT_LINE",
    "requestedAmount": 10000000.00
  }'
```

### CryptoPro EDS Mock (`CryptoProMockController`)

#### `POST /mock/cryptopro/verify`
- **Request body (`CryptoProVerifyRequest`):**
  - `documentSha256` (`String`, `@NotBlank`)
  - `signatureBase64` (`String`, `@NotBlank`)
  - `signerInn` (`String`, `@NotBlank`)
- **Response (`200 OK`, `CryptoProVerifyResponse`):** `valid`, `certificateThumbprint`, `signerSubject`, `verifiedAt`, `failureReason`.

### ABS Mock (`AbsMockController`)

#### `GET /mock/abs/received-deals`
- **Response (`200 OK`):** JSON array of `DealClosedEvent` objects received from `corp.deals.closed`.

#### `DELETE /mock/abs/received-deals`
- **Response (`204 No Content`):** Clears the in-memory `receivedDeals` list.

---

## Error Handling

Handled by `MockExceptionHandler` returning RFC 7807-compatible `ApiErrorResponse` (`com.corpbank.common.api.ApiErrorResponse`):

| Exception | HTTP Status | Error Code / Title |
| :--- | :--- | :--- |
| `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` | `400 Bad Request` | `VALIDATION_FAILED` / `"Validation Failed"` with `errors[]` (`field`, `message`) |
| `MockNotFoundException` | `404 Not Found` | `"Not Found"` |
| `SimulatedExternalFailureException` | `500` or `503` | `"Simulated External Failure"` |

---

## Logging & PII Masking

[`src/main/resources/logback-spring.xml`](src/main/resources/logback-spring.xml) includes `logback-common.xml` from `common-lib`, applying `%maskPii(...)` (`PiiMaskingCompositeConverter` / `PiiMaskingUtils`) to all console log output so raw INNs, passport numbers, and labeled personal names are masked automatically.

---

## Build, Run & Docker

### Run Locally via Maven
```bash
# Build common-lib and external-mocks-service
./mvnw -pl external-mocks-service -am package -DskipTests -B

# Run tests only for this module
./mvnw -pl external-mocks-service test -B

# Start locally (requires Kafka on localhost:9092 or set KAFKA_BOOTSTRAP_SERVERS)
./mvnw -pl external-mocks-service spring-boot:run
```

### Docker Image (`Dockerfile`) & Compose
- Multi-stage build using `eclipse-temurin:17-jdk-alpine` (builds via `mvn -pl external-mocks-service -am package -DskipTests -B`) and `eclipse-temurin:17-jre-alpine` running as non-root `appuser` (`appgroup`).
- Exposes port `8085`.
- In [`../docker-compose.yml`](../docker-compose.yml), runs as container `corp-external-mocks`, depends on healthy `corp-kafka` and completed `corp-kafka-init`, sets `KAFKA_BOOTSTRAP_SERVERS=corp-kafka:29092`, and defines a healthcheck on `http://localhost:8085/actuator/health`.

---

## Test Suite

| Test Class | Type | Coverage |
| :--- | :--- | :--- |
| [`MockControllersWebMvcTest`](src/test/java/com/corpbank/mocks/controller/MockControllersWebMvcTest.java) | `@WebMvcTest` | MDM Legal Entity/IE/404/400 responses; FNS `STOP_FACTOR` (`*999`) & `OK`; SPARK `WARNING` (`*555`); BKI `OK`; Anti-Fraud `OK` and `X-Simulate-Error: true` (`503`); CryptoPro valid Base64 & `"INVALID"`; `GET /mock/abs/received-deals` |
| [`AbsDealsListenerIntegrationTest`](src/test/java/com/corpbank/mocks/kafka/AbsDealsListenerIntegrationTest.java) | `@SpringBootTest` + `@EmbeddedKafka` | Publishes `DealClosedEvent` to `corp.deals.closed` and verifies `AbsDealsListener` consumes and exposes it via `getReceivedDeals()` |
