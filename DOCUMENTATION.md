# Payment Orchestrator — Technical Documentation

## Table of Contents

1. [High-Level System Overview](#1-high-level-system-overview)
2. [Functional Requirements](#2-functional-requirements)
3. [Non-Functional Requirements](#3-non-functional-requirements)
4. [Architecture](#4-architecture)
5. [Integration Points](#5-integration-points)
6. [Input and Output Parameters](#6-input-and-output-parameters)
7. [Core Flows](#7-core-flows)
8. [Performance Considerations & Metrics](#8-performance-considerations--metrics)
9. [Development Prompts (Vibe Coding)](#9-development-prompts-vibe-coding)
10. [Security & Operational Notes](#10-security--operational-notes)
11. [Deployment](#11-deployment)
12. [Design Decisions & Future Enhancements](#12-design-decisions--future-enhancements)

---

## 1. High-Level System Overview

### 1.1 Purpose

The Payment Orchestrator is a backend service that sits between client applications (e-commerce checkout, mobile apps, billing systems) and external Payment Service Providers (PSPs). Its role is to **accept payment requests, route them to the correct provider, handle failures gracefully, and return a consistent, trackable payment outcome**.

This assignment implements a simplified version of platforms like **Yuno**, focused on backend orchestration rather than UI or full PSP certification.

### 1.2 Position in the Broader System

In a production payment ecosystem, this service would typically be one component among several:

```mermaid
flowchart LR
    subgraph ClientLayer [Client Layer]
        WebApp[Web / Mobile App]
        Billing[Billing Service]
    end

    subgraph OrchestrationLayer [Orchestration Layer]
        PO[Payment Orchestrator]
    end

    subgraph ProviderLayer [Provider Layer]
        PSA[Provider A - Cards]
        PSB[Provider B - UPI]
    end

    subgraph DataLayer [Data Layer]
        PG[(PostgreSQL)]
        RD[(Redis)]
    end

    subgraph SupportLayer [Supporting Services]
        Notify[Notification Service]
        Recon[Reconciliation / Reporting]
        Fraud[Fraud / Risk Engine]
    end

    WebApp --> PO
    Billing --> PO
    PO --> PSA
    PO --> PSB
    PO --> PG
    PO --> RD
    PO -.-> Notify
    PO -.-> Recon
    PO -.-> Fraud
```

| Role | How this service fits |
|---|---|
| **Upstream clients** | Call Create/Fetch Payment APIs instead of integrating with each PSP directly |
| **Downstream PSPs** | Receive routed charge requests via provider connectors |
| **Persistence** | PostgreSQL stores authoritative payment records for audit and reconciliation |
| **Idempotency store** | Redis prevents duplicate charges from client retries or network timeouts |
| **Future integrations** | Webhooks, fraud scoring, and settlement systems would plug in at the orchestration layer |

### 1.3 Scope of This Implementation

| In scope | Out of scope (future) |
|---|---|
| Create and fetch payment APIs | Merchant dashboard / frontend |
| CARD → A, UPI → B routing | Real PSP SDK integration |
| Retry, failover, idempotency | Webhook callbacks from PSPs |
| Status lifecycle tracking | Multi-currency FX conversion |
| Mock provider connectors | Production auth / PCI vault |

---

## 2. Functional Requirements

Each requirement maps to a concrete implementation in the codebase.

| ID | Requirement | Description | Implementation |
|---|---|---|---|
| FR-01 | Create Payment | Accept a payment request and initiate processing | `POST /api/v1/payments`, `PaymentOrchestrationService.createPayment()` |
| FR-02 | Fetch Payment | Retrieve payment status and metadata by ID | `GET /api/v1/payments/{paymentId}`, `PaymentOrchestrationService.getPayment()` |
| FR-03 | Payment Method Routing | Route payments based on method | `RoutingEngine`: `CARD` → Provider A, `UPI` → Provider B |
| FR-04 | Retry on Transient Failure | Re-attempt provider calls for retryable errors | `PaymentOrchestrationService.executeWithRetry()` |
| FR-05 | Failover | Use backup provider when primary exhausts retries | CARD: Provider A → Provider B when failover enabled |
| FR-06 | Idempotency | Duplicate requests with same key return same outcome | `IdempotencyService` (Redis) + unique DB constraint |
| FR-07 | Status Tracking | Track payment through lifecycle states | `PaymentStatus` enum persisted on `Payment` entity |
| FR-08 | Input Validation | Reject malformed requests before processing | Jakarta Validation on DTOs and headers |
| FR-09 | Error Reporting | Return structured errors for client handling | `GlobalExceptionHandler`, `ErrorResponse` DTO |
| FR-10 | Health Check | Confirm service availability | `GET /api/v1/payments/health` |

### 2.1 Payment Status State Machine

```mermaid
stateDiagram-v2
    [*] --> PENDING: Payment record created
    PENDING --> PROCESSING: Provider selected
    PROCESSING --> SUCCEEDED: Provider accepts charge
    PROCESSING --> FAILED: Hard decline or retries/failover exhausted
    SUCCEEDED --> [*]
    FAILED --> [*]
```

| Status | Meaning |
|---|---|
| `PENDING` | Record created; provider not yet invoked |
| `PROCESSING` | Charge request sent to a provider |
| `SUCCEEDED` | Provider accepted the payment |
| `FAILED` | Provider rejected or all recovery attempts failed |

---

## 3. Non-Functional Requirements

| ID | Category | Requirement | Target / Approach |
|---|---|---|---|
| NFR-01 | **Reliability** | No duplicate charges for retried client requests | Idempotency key + Redis lock + DB uniqueness |
| NFR-02 | **Availability** | Graceful degradation on transient PSP outages | Configurable retry (default 3) + CARD failover |
| NFR-03 | **Consistency** | Payment state is durable and queryable after creation | PostgreSQL as source of truth |
| NFR-04 | **Performance** | Create payment responds within acceptable latency | Sync path; see [Section 8](#8-performance-considerations--metrics) |
| NFR-05 | **Scalability** | Stateless app tier; externalized state | Redis + PostgreSQL; horizontal scaling of app instances |
| NFR-06 | **Security** | Validate all inputs; no sensitive data in logs | Bean Validation; mock providers (no real PAN storage) |
| NFR-07 | **Observability** | Structured logging at orchestration decision points | SLF4J logs in service and provider layers |
| NFR-08 | **Maintainability** | Clear layer separation and testability | Controller → Service → Routing → Provider pattern |
| NFR-09 | **Configurability** | Retry, failover, and failure simulation via config | `application.yml` properties |
| NFR-10 | **Testability** | Automated unit tests for core logic | JUnit 5 + Mockito (see [TEST_CASES.md](TEST_CASES.md)) |

---

## 4. Architecture

### 4.1 Layered Design

| Layer | Responsibility | Components |
|---|---|---|
| Controller | HTTP API, validation, response mapping | `PaymentController`, `GlobalExceptionHandler` |
| Service | Business orchestration, idempotency coordination | `PaymentOrchestrationService`, `IdempotencyService` |
| Routing | Route payment methods to PSPs | `RoutingEngine` |
| Provider Connectors | External PSP integration (mocked) | `ProviderAConnector`, `ProviderBConnector` |
| Persistence | Durable payment records | PostgreSQL + `PaymentRepository` |
| Idempotency Store | Fast duplicate-request protection | Redis + `IdempotencyService` |

### 4.2 Request Flow Diagram

```mermaid
flowchart TD
    Client --> PaymentController
    PaymentController --> PaymentOrchestrationService
    PaymentOrchestrationService --> IdempotencyService
    PaymentOrchestrationService --> RoutingEngine
    PaymentOrchestrationService --> PaymentRepository
    RoutingEngine --> ProviderAConnector
    RoutingEngine --> ProviderBConnector
    IdempotencyService --> Redis[(Redis)]
    PaymentRepository --> PostgreSQL[(PostgreSQL)]
```

---

## 5. Integration Points

### 5.1 External Integration Summary

| Integration | Direction | Protocol | Purpose | Component |
|---|---|---|---|---|
| Client Application | Inbound | HTTP/REST JSON | Create and fetch payments | `PaymentController` |
| PostgreSQL | Outbound | JDBC (JPA/Hibernate) | Persist payment records | `PaymentRepository` |
| Redis | Outbound | Redis protocol (Lettuce) | Idempotency cache and locks | `IdempotencyService` |
| Provider A (Cards) | Outbound | Internal mock API | Process CARD payments | `ProviderAConnector` |
| Provider B (UPI/Cards) | Outbound | Internal mock API | Process UPI; CARD failover | `ProviderBConnector` |

### 5.2 Client Integration Contract

Clients integrate by:

1. Sending `POST /api/v1/payments` with a unique `Idempotency-Key` per logical payment attempt.
2. Storing the returned `id` for status polling or reconciliation.
3. Calling `GET /api/v1/payments/{paymentId}` to retrieve current status.
4. Handling HTTP status codes: `201` (success), `202` (failed terminal), `400` (validation), `409` (conflict), `404` (not found).

### 5.3 Database Integration

| Table | Key constraints | Access pattern |
|---|---|---|
| `payments` | PK: `id`; UNIQUE: `idempotency_key` | Write on create; read on fetch and idempotency lookup |

Connection configuration (`application.yml`):

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/payments
    username: postgres
    password: postgres
```

### 5.4 Redis Integration

| Key pattern | Value | TTL | Purpose |
|---|---|---|---|
| `idempotency:{key}` | Serialized `PaymentResponse` JSON | 24h (configurable) | Cached idempotent response |
| `idempotency:{key}:lock` | `"1"` | 24h | In-flight request lock |
| `idempotency:{key}:payment-id` | UUID string | 24h | Payment ID cross-reference |

### 5.5 Provider Connector Integration

Provider connectors abstract PSP communication. In production these would call HTTPS APIs with authentication, timeouts, and circuit breakers. In this assignment they simulate behavior locally.

| Provider | Supported methods | Primary / backup | Reference format |
|---|---|---|---|
| Provider A | `CARD` | Primary for CARD | `PA-{paymentId}` |
| Provider B | `UPI`, `CARD` | Primary for UPI; backup for CARD | `PB-{paymentId}` |

Simulated failure configuration:

```yaml
payment:
  provider-a:
    failure-rate: 0.0   # 0.0 = always succeed
  provider-b:
    failure-rate: 0.0
```

---

## 6. Input and Output Parameters

### 6.1 Create Payment — `POST /api/v1/payments`

#### Request Headers

| Parameter | Type | Required | Constraints | Description |
|---|---|---|---|---|
| `Content-Type` | String | Yes | Must be `application/json` | Request body format |
| `Idempotency-Key` | String | Yes | 8–128 characters | Client-generated unique key per payment attempt |

#### Request Body (`CreatePaymentRequest`)

| Parameter | Type | Required | Constraints | Description |
|---|---|---|---|---|
| `amount` | Decimal | Yes | `> 0`, max 2 decimal places | Payment amount |
| `currency` | String | Yes | Exactly 3 uppercase letters (ISO 4217) | e.g. `USD`, `INR` |
| `paymentMethod` | Enum | Yes | `CARD` or `UPI` | Determines routing |

**Example request:**

```json
{
  "amount": 150.00,
  "currency": "USD",
  "paymentMethod": "CARD"
}
```

#### Response Body (`PaymentResponse`)

| Parameter | Type | Always present | Description |
|---|---|---|---|
| `id` | UUID | Yes | Unique payment identifier |
| `idempotencyKey` | String | Yes | Echo of request idempotency key |
| `amount` | Decimal | Yes | Payment amount |
| `currency` | String | Yes | ISO currency code |
| `paymentMethod` | Enum | Yes | `CARD` or `UPI` |
| `status` | Enum | Yes | `PENDING`, `PROCESSING`, `SUCCEEDED`, `FAILED` |
| `providerId` | Enum | If processed | `PROVIDER_A` or `PROVIDER_B` |
| `providerReference` | String | On success | External PSP transaction reference |
| `failureReason` | String | On failure | Human-readable failure description |
| `attemptCount` | Integer | Yes | Total provider charge attempts |
| `failoverUsed` | Boolean | Yes | Whether failover path was used |
| `createdAt` | ISO-8601 timestamp | Yes | Record creation time (UTC) |
| `updatedAt` | ISO-8601 timestamp | Yes | Last update time (UTC) |

#### HTTP Response Codes

| Code | Condition |
|---|---|
| `201 Created` | Payment succeeded (`status = SUCCEEDED`) |
| `202 Accepted` | Payment failed or non-success terminal state |
| `400 Bad Request` | Validation error or missing header |
| `409 Conflict` | Duplicate in-flight idempotency request |
| `500 Internal Server Error` | Unexpected server failure |

#### Error Response (`ErrorResponse`)

| Parameter | Type | Description |
|---|---|---|
| `timestamp` | ISO-8601 | Error occurrence time |
| `status` | Integer | HTTP status code |
| `error` | String | HTTP reason phrase |
| `message` | String | Human-readable summary |
| `path` | String | Request URI |
| `details` | String[] | Field-level validation errors (if applicable) |

---

### 6.2 Fetch Payment — `GET /api/v1/payments/{paymentId}`

#### Path Parameters

| Parameter | Type | Required | Constraints | Description |
|---|---|---|---|---|
| `paymentId` | UUID | Yes | Valid UUID v4 format | Payment identifier from create response |

#### Response

Returns `PaymentResponse` (same schema as create).

| Code | Condition |
|---|---|
| `200 OK` | Payment found |
| `400 Bad Request` | Invalid UUID format |
| `404 Not Found` | Payment does not exist |

---

### 6.3 Health Check — `GET /api/v1/payments/health`

| Direction | Parameter | Type | Description |
|---|---|---|---|
| Output | Body | String | `"ok"` when service is running |
| Output | HTTP Status | Integer | `200 OK` |

---

## 7. Core Flows

### 7.1 Create Payment Flow

1. Client sends `POST /api/v1/payments` with `Idempotency-Key` header.
2. Service checks Redis for a cached response for the same key.
3. If not cached, service checks PostgreSQL for an existing payment with the same idempotency key.
4. Service acquires a Redis lock to prevent concurrent duplicate processing.
5. Payment record is created in `PENDING` status.
6. Routing engine selects primary provider: `CARD` → A, `UPI` → B.
7. Orchestrator executes provider charge with retry policy.
8. On retryable primary failure (CARD only), orchestrator fails over to Provider B.
9. Final status is persisted and response is cached in Redis.

### 7.2 Retry & Failover Policy

| Setting | Default | Description |
|---|---|---|
| `payment.orchestration.max-retries` | `3` | Attempts per provider before giving up |
| `payment.orchestration.retry-delay-ms` | `100` | Pause between retry attempts |
| `payment.orchestration.failover-enabled` | `true` | Enable CARD failover A → B |

| Error type | Behavior |
|---|---|
| Transient (retryable) | Retry up to `max-retries`; CARD may failover to Provider B |
| Hard decline (non-retryable) | Stop immediately; mark `FAILED`; no failover |

### 7.3 Idempotency Strategy

| Layer | Mechanism |
|---|---|
| Redis | Fast cache of prior response; lock for in-flight requests |
| PostgreSQL | Unique constraint on `idempotency_key` for durable deduplication |
| TTL | Default 24 hours (`payment.idempotency.ttl-hours`) |

---

## 8. Performance Considerations & Metrics

### 8.1 Latency Budget (Single Payment — Happy Path)

| Stage | Expected latency | Notes |
|---|---|---|
| Idempotency Redis lookup | 1–5 ms | Local Redis |
| DB insert + update | 5–20 ms | Depends on PostgreSQL load |
| Provider charge (mock) | &lt; 1 ms | Simulated; real PSPs add 200–2000 ms |
| **Total (local, happy path)** | **~20–50 ms** | Excluding network to client |

With retries and failover (worst case, default config):

| Scenario | Additional latency |
|---|---|
| 3 retries × 100 ms delay | +300 ms |
| Failover + 3 retries on Provider B | +300 ms |
| **Worst-case approximate total** | **~650 ms + provider time** |

### 8.2 Throughput Considerations

| Factor | Impact |
|---|---|
| Synchronous orchestration | Each request holds a thread until provider responds |
| Redis idempotency | O(1) lookup; scales horizontally with connection pooling |
| PostgreSQL writes | One insert + one update per payment; index on `idempotency_key` |
| Recommended production tuning | Connection pool sizing, async provider calls, circuit breakers |

### 8.3 Metrics to Capture

| Metric | Type | Description | How to capture |
|---|---|---|---|
| `payment.create.latency_ms` | Timer | End-to-end create payment duration | APM / Micrometer |
| `payment.create.total` | Counter | Total create requests | Micrometer counter |
| `payment.create.success` | Counter | Successful payments | Increment on `SUCCEEDED` |
| `payment.create.failure` | Counter | Failed payments | Increment on `FAILED` |
| `payment.retry.total` | Counter | Retry attempts across all payments | Increment in `executeWithRetry()` |
| `payment.failover.total` | Counter | Failover events | Increment when failover used |
| `payment.idempotency.cache_hit` | Counter | Redis cache hits | Increment in `IdempotencyService` |
| `payment.provider.latency_ms` | Timer | Per-provider charge duration | Wrap `provider.charge()` |
| `payment.provider.error` | Counter | Provider errors by type | Tag: retryable / non-retryable |

### 8.4 Manual Performance Measurement

**Single request timing with curl:**

```bash
curl -w "\n\nDNS: %{time_namelookup}s\nConnect: %{time_connect}s\nTTFB: %{time_starttransfer}s\nTotal: %{time_total}s\n" \
  -o /dev/null -s \
  -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: perf-test-001" \
  -d '{"amount": 100.00, "currency": "USD", "paymentMethod": "CARD"}'
```

**Sample load test with Apache Bench (100 requests, 10 concurrent):**

```bash
# Create a file with the request body first
ab -n 100 -c 10 -p payment.json -T application/json \
  -H "Idempotency-Key: perf-ab-test" \
  http://localhost:8080/api/v1/payments
```

> **Note:** Use a unique idempotency key per request in real load tests to avoid cache hits skewing results.

### 8.5 Performance Test Scenarios

| ID | Scenario | Success criteria |
|---|---|---|
| PERF-01 | 100 sequential CARD payments | p95 &lt; 200 ms (local mock providers) |
| PERF-02 | 50 concurrent UPI payments | No 5xx errors; all return valid response |
| PERF-03 | Idempotent replay (same key × 100) | All return identical response; no duplicate DB rows |
| PERF-04 | Provider A failure rate 0.8 | Failover completes; p95 &lt; 1 s with default retry config |

### 8.6 Production Recommendations

- Add **Spring Boot Actuator** + **Micrometer** for `/actuator/metrics` and Prometheus export.
- Set provider HTTP timeouts (connect: 2 s, read: 10 s) when integrating real PSPs.
- Use **async processing** for long-running provider calls to free HTTP threads.
- Monitor **Redis memory** usage as idempotency key volume grows.
- Alert on elevated `payment.create.failure` rate and `payment.failover.total` spikes.

---

## 9. Development Prompts (Vibe Coding)

This project was built using AI-assisted development. The prompts below reflect how the work actually progressed — starting broad, then getting more specific as implementation details surfaced. Prompts are paraphrased from the real session but capture the intent accurately.

### Session 1 — Project setup and scaffolding

**Prompt:**
> I have a take-home assignment to build a payment orchestrator in Java/Spring Boot. There's already a barebones repo with a health endpoint and docker-compose for postgres + redis. Can you flesh out the project structure? I need controller → service → routing engine → provider connectors, and JPA for persistence.

**Outcome:** Updated `pom.xml` with Spring Web, JPA, Redis, and Validation dependencies. Created package layout under `com.yuno.payment`.

---

**Prompt:**
> Use Java 21 and Spring Boot 3.3. Keep it simple — no Lombok. Providers can be mocked for now since I don't have real PSP credentials.

**Outcome:** Plain Java entities and records for DTOs. `ProviderAConnector` and `ProviderBConnector` as `@Component` mocks.

---

### Session 2 — Core payment flow

**Prompt:**
> Implement POST /api/v1/payments and GET /api/v1/payments/{id}. Request body should have amount, currency (3-letter ISO), and paymentMethod (CARD or UPI). Require an Idempotency-Key header on create.

**Outcome:** `PaymentController`, `CreatePaymentRequest`, `PaymentResponse`, validation annotations.

---

**Prompt:**
> Routing rules: CARD goes to Provider A, UPI goes to Provider B. Put this in a dedicated RoutingEngine class, not inside the service.

**Outcome:** `RoutingEngine` with `routePrimary()` and `routeFailover()`.

---

**Prompt:**
> Payment should go through statuses — PENDING, PROCESSING, SUCCEEDED, FAILED. Persist everything in postgres including which provider was used and how many attempts were made.

**Outcome:** `Payment` entity with status enum, `attemptCount`, `failoverUsed`, `providerReference`, timestamps.

---

### Session 3 — Retry, failover, and idempotency

**Prompt:**
> If the provider throws a transient error, retry up to 3 times with a short delay between attempts. Make retry count and delay configurable in application.yml.

**Outcome:** `executeWithRetry()` in `PaymentOrchestrationService`, `OrchestrationProperties` config record.

---

**Prompt:**
> For CARD only — if Provider A fails after all retries with a retryable error, fail over to Provider B. UPI should stay on Provider B with no failover. Add a flag on the payment response so I can tell if failover happened.

**Outcome:** Failover logic gated by `failoverEnabled` config; `failoverUsed` field on response.

---

**Prompt:**
> For idempotency I want both redis and postgres — redis for fast cache lookups, postgres unique constraint as the source of truth. If the same Idempotency-Key comes in twice, return the same response without charging again. Also handle the case where two requests hit at the same time with the same key.

**Outcome:** `IdempotencyService` with Redis cache, lock (`SETNX`), and DB fallback. `409 Conflict` on lock contention.

---

**Prompt:**
> Providers should simulate failures for testing — something like a configurable failure rate in yaml. Half transient (retryable), half hard decline (non-retryable).

**Outcome:** `payment.provider-a.failure-rate` and `payment.provider-b.failure-rate` properties.

---

### Session 4 — Error handling and polish

**Prompt:**
> Add a global exception handler. Return JSON errors with timestamp, status, message, and field-level details for validation failures. Missing Idempotency-Key should be 400 not 500.

**Outcome:** `GlobalExceptionHandler`, `ErrorResponse` DTO, handlers for validation, missing headers, and invalid UUIDs.

---

**Prompt:**
> Return 201 when payment succeeds, 202 when it fails. 404 for unknown payment ID on GET.

**Outcome:** HTTP status mapping in controller and exception handler.

---

### Session 5 — Tests

**Prompt:**
> Write unit tests — routing engine tests for CARD→A and UPI→B, service tests for idempotency cache hit and failover scenario, controller tests with MockMvc for happy path and validation errors. Use JUnit 5 and Mockito, no testcontainers for now.

**Outcome:** `RoutingEngineTest`, `PaymentOrchestrationServiceTest`, `PaymentControllerTest` (15 tests total).

---

**Prompt:**
> The failover test should verify Provider A gets called exactly 3 times before it switches to B.

**Outcome:** Updated `PaymentOrchestrationServiceTest` with `times(3)` verification on provider A.

---

### Session 6 — Documentation

**Prompt:**
> Write a proper DOCUMENTATION.md — architecture diagram, API reference, data model, create payment flow step by step. Separate TEST_CASES.md with positive and negative scenarios.

**Outcome:** Initial `DOCUMENTATION.md`, `TEST_CASES.md`, updated `README.md`.

---

**Prompt:**
> Reviewers want test cases classified as Sanity, Regression, and Integration. Also need explicit functional vs non-functional requirements, integration points with input/output params, performance notes, and a section documenting the AI prompts I used to build this.

**Outcome:** Expanded documentation with FR/NFR tables, integration point specs, performance metrics section, and this vibe coding section.

---

**Prompt:**
> The prompts section reads too formal — make it sound like how I'd actually talk to the AI while building, not like I'm copy-pasting the assignment brief.

**Outcome:** Rewrote this section into an iterative session-based format (this version).

---

### Prompt patterns that worked well

| Pattern | Example | Why it helped |
|---|---|---|
| **Layer-specific ask** | "Put routing in a dedicated RoutingEngine class" | Kept architecture clean |
| **Constraint upfront** | "No Lombok, Java 21, mock providers" | Avoided unwanted dependencies |
| **Edge case follow-up** | "What if two requests hit with the same key at the same time?" | Surfaced lock/contention handling |
| **Verify behavior** | "Provider A should be called exactly 3 times before failover" | Led to precise test assertions |
| **Incremental docs** | "Add FR/NFR tables and classify tests by Sanity/Regression/Integration" | Documentation grew with the code |

### Prompt patterns to avoid

| Anti-pattern | Problem |
|---|---|
| Pasting the entire assignment without context | AI generates everything at once; harder to review |
| "Make it production-ready" (too vague) | Scope creep — auth, K8s, monitoring all at once |
| Skipping test prompts until the end | Core logic gets refactored without test safety net |

---

## 10. Security & Operational Notes

- Input validation via Jakarta Bean Validation on API payloads and headers.
- Idempotency keys prevent duplicate financial side effects from client retries.
- Error responses avoid leaking internal stack traces.
- No real card data (PAN/CVV) is stored — mock providers only.
- Database credentials and Redis host should be externalized via environment variables in production.

**Recommended production hardening (out of assignment scope):**

- TLS termination and API authentication (OAuth2 / mTLS)
- Rate limiting and IP allowlisting
- PCI-DSS compliant tokenization for card data
- Structured audit logging and secret management (Vault/KMS)
- OWASP-aligned input sanitization and dependency scanning

---

## 11. Deployment

### 11.1 Local Development

```bash
docker compose up -d
mvn spring-boot:run
```

### 11.2 Build Artifact

```bash
mvn clean package
java -jar target/payment-orchestrator-1.0.0.jar
```

### 11.3 Infrastructure Dependencies

| Service | Version | Port | Purpose |
|---|---|---|---|
| PostgreSQL | 16 | 5432 | Payment persistence |
| Redis | 7 | 6379 | Idempotency store |

Both are provided via `docker-compose.yml`.

### 11.4 Configuration Reference

| Property | Default | Description |
|---|---|---|
| `payment.orchestration.max-retries` | `3` | Retry attempts per provider |
| `payment.orchestration.retry-delay-ms` | `100` | Delay between retries |
| `payment.orchestration.failover-enabled` | `true` | Enable CARD failover A → B |
| `payment.idempotency.ttl-hours` | `24` | Redis idempotency TTL |
| `payment.provider-a.failure-rate` | `0.0` | Simulated failure rate for Provider A |
| `payment.provider-b.failure-rate` | `0.0` | Simulated failure rate for Provider B |

---

## 12. Design Decisions & Future Enhancements

### 12.1 Design Decisions

| Decision | Rationale |
|---|---|
| Redis + DB idempotency | Redis for speed; PostgreSQL for durable uniqueness |
| Synchronous orchestration | Simplifies assignment scope; preserves retry/failover behavior |
| Mock PSP connectors | Deterministic testing without external network dependencies |
| Failover limited to CARD | Matches assignment routing requirements |

### 12.2 Future Enhancements

- Async webhook-based status updates from providers
- Provider health scoring and dynamic routing
- Spring Boot Actuator + Prometheus metrics export
- Dead-letter queue for unrecoverable failures
- Reconciliation and settlement reporting
- Multi-region active-active deployment

---

## Related Documents

- [TEST_CASES.md](TEST_CASES.md) — classified test scenarios (Sanity, Regression, Integration)
- [README.md](README.md) — quick start guide
