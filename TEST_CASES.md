# Test Cases

Comprehensive test scenarios for the Payment Orchestrator, classified by importance: **Sanity**, **Regression**, and **Integration**. Includes positive and negative cases.

## Test Classification Legend

| Type | Purpose | When to run |
|---|---|---|
| **Sanity** | Verify core functionality works after deployment or environment change | Every deploy, smoke test, demo |
| **Regression** | Ensure previously working behavior is not broken after code changes | Every PR merge, release candidate |
| **Integration** | Validate end-to-end flows across components (API, DB, Redis, providers) | Nightly, pre-release, environment validation |

## Automated Unit Test Coverage

| Test Class | Type | Scenarios covered |
|---|---|---|
| `RoutingEngineTest` | Regression | Primary routing, failover eligibility |
| `PaymentOrchestrationServiceTest` | Regression | Idempotency, retry, failover, failure handling |
| `PaymentControllerTest` | Regression | API validation, HTTP responses |

Run automated tests:

```bash
mvn test
```

---

## Master Test Matrix

### 1. Create Payment API

#### Positive Scenarios

| ID | Type | Scenario | Steps | Expected Result | Automated |
|---|---|---|---|---|---|
| CP-P01 | Sanity | Create CARD payment successfully | POST valid body, `paymentMethod=CARD`, unique idempotency key | `201 Created`, `status=SUCCEEDED`, `providerId=PROVIDER_A` | Partial |
| CP-P02 | Sanity | Create UPI payment successfully | POST valid body, `paymentMethod=UPI`, unique idempotency key | `201 Created`, `status=SUCCEEDED`, `providerId=PROVIDER_B` | Partial |
| CP-P03 | Regression | Idempotent replay returns same result | Repeat POST with same `Idempotency-Key` | Same payment ID/status; no duplicate charge | Yes |
| CP-P04 | Integration | Payment persisted with timestamps | Create payment, then GET by ID | `createdAt` and `updatedAt` populated in DB | No |
| CP-P05 | Regression | Retry succeeds after transient failure | Set Provider A `failure-rate > 0`, create CARD payment | Payment succeeds within retry budget | Yes |
| CP-P06 | Regression | Failover when Provider A unavailable | Force A transient failures, B healthy | `failoverUsed=true`, `providerId=PROVIDER_B` | Yes |
| CP-P07 | Regression | Failed payment returns terminal status | Force non-retryable provider rejection | `status=FAILED`, `failureReason` populated | Yes |
| CP-P08 | Integration | End-to-end CARD flow | POST → GET by returned ID | Consistent data across create and fetch | No |
| CP-P09 | Integration | End-to-end UPI flow | POST → GET by returned ID | Provider B reference present | No |

#### Negative Scenarios

| ID | Type | Scenario | Steps | Expected Result | Automated |
|---|---|---|---|---|---|
| CP-N01 | Sanity | Missing idempotency header | POST without `Idempotency-Key` | `400 Bad Request` | No |
| CP-N02 | Regression | Idempotency key too short | POST with key length &lt; 8 | `400 Bad Request` | No |
| CP-N03 | Sanity | Invalid amount (zero) | POST with `"amount": 0` | `400 Bad Request` | Yes |
| CP-N04 | Regression | Invalid amount (negative) | POST with negative amount | `400 Bad Request` | No |
| CP-N05 | Regression | Invalid currency format | POST with `"currency": "US"` | `400 Bad Request` | Yes |
| CP-N06 | Regression | Missing payment method | POST without `paymentMethod` | `400 Bad Request` | No |
| CP-N07 | Regression | Invalid payment method value | POST with unsupported enum | `400 Bad Request` | No |
| CP-N08 | Sanity | Malformed JSON body | POST with invalid JSON | `400 Bad Request` | No |
| CP-N09 | Integration | Concurrent duplicate idempotency request | Two parallel POSTs with same key | One succeeds; other `409 Conflict` or cached result | No |
| CP-N10 | Regression | All retries and failover exhausted | Both providers fail transiently | `status=FAILED`; reason includes primary + failover | No |
| CP-N11 | Integration | Postgres unavailable during create | Stop PostgreSQL, POST payment | `500` or connection error | No |
| CP-N12 | Integration | Redis unavailable during create | Stop Redis, POST payment | Graceful error (no duplicate charge on recovery) | No |

---

### 2. Fetch Payment API

#### Positive Scenarios

| ID | Type | Scenario | Steps | Expected Result | Automated |
|---|---|---|---|---|---|
| FP-P01 | Sanity | Fetch existing payment | GET `/api/v1/payments/{id}` | `200 OK` with full payload | Yes |
| FP-P02 | Regression | Fetch failed payment | Create failed payment, GET by ID | `status=FAILED`, `failureReason` present | No |
| FP-P03 | Integration | Fetch after idempotent replay | Create twice with same key, fetch once | Consistent status and provider details | No |

#### Negative Scenarios

| ID | Type | Scenario | Steps | Expected Result | Automated |
|---|---|---|---|---|---|
| FP-N01 | Sanity | Payment ID not found | GET random UUID | `404 Not Found` | Yes |
| FP-N02 | Regression | Invalid UUID format | GET `/api/v1/payments/not-a-uuid` | `400 Bad Request` | No |

---

### 3. Routing Engine

#### Positive Scenarios

| ID | Type | Scenario | Input | Expected Result | Automated |
|---|---|---|---|---|---|
| RT-P01 | Sanity | CARD primary route | `paymentMethod=CARD` | Provider A selected | Yes |
| RT-P02 | Sanity | UPI primary route | `paymentMethod=UPI` | Provider B selected | Yes |
| RT-P03 | Regression | CARD failover route | Primary A failed transiently | Provider B on failover | Yes |

#### Negative Scenarios

| ID | Type | Scenario | Input | Expected Result | Automated |
|---|---|---|---|---|---|
| RT-N01 | Regression | UPI failover unavailable | UPI primary B fails | No failover configured | Yes |
| RT-N02 | Integration | Missing provider registration | Provider bean absent | Startup failure | No |

---

### 4. Retry & Failover

#### Positive Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| RF-P01 | Regression | Transient error retried until success | `attemptCount` increments; final `SUCCEEDED` | Yes |
| RF-P02 | Regression | Failover after retry exhaustion | A attempted `max-retries` times before B | Yes |
| RF-P03 | Regression | Non-retryable error stops immediately | Single attempt; no failover | Yes |

#### Negative Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| RF-N01 | Regression | Retry delay interrupted | Safe failure propagation | No |
| RF-N02 | Regression | Failover disabled | CARD stays on A; fails after retries | No |

---

### 5. Idempotency

#### Positive Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| ID-P01 | Regression | Redis cache hit | Immediate identical response | Yes |
| ID-P02 | Integration | DB fallback for existing key | Existing payment returned and re-cached | No |
| ID-P03 | Integration | TTL expiry behavior | After TTL, same key behavior per business rules | No |

#### Negative Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| ID-N01 | Integration | Lock contention | `409 Conflict` for in-flight duplicate | Yes |
| ID-N02 | Integration | Corrupted cache payload | Cache ignored; DB lookup used | No |

---

### 6. Payment Status Tracking

#### Positive Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| ST-P01 | Regression | Initial status pending | Record starts as `PENDING` | No |
| ST-P02 | Integration | Processing status during charge | `PROCESSING` with provider ID | No |
| ST-P03 | Sanity | Success with provider reference | `SUCCEEDED` + reference stored | Partial |
| ST-P04 | Regression | Failure with reason | `FAILED` + reason stored | Yes |

#### Negative Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| ST-N01 | Integration | Partial failure before persistence | No success response without terminal DB state | No |

---

### 7. Health & Infrastructure

#### Positive Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| HL-P01 | Sanity | Health endpoint | `GET /health` returns `ok` | No |
| HL-P02 | Integration | App starts with Postgres + Redis | Spring Boot startup succeeds | No |

#### Negative Scenarios

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| HL-N01 | Integration | Postgres unavailable at startup | Fail fast with datasource error | No |
| HL-N02 | Integration | Redis unavailable during create | Server error; no data corruption | No |

---

### 8. Performance

| ID | Type | Scenario | Expected Result | Automated |
|---|---|---|---|---|
| PERF-01 | Integration | 100 sequential CARD payments | p95 &lt; 200 ms (local mock) | No |
| PERF-02 | Integration | 50 concurrent UPI payments | No 5xx; valid responses | No |
| PERF-03 | Regression | Idempotent replay × 100 | Identical responses; single DB row | No |
| PERF-04 | Integration | Provider A failure rate 0.8 | Failover completes; p95 &lt; 1 s | No |

---

## Test Execution Plan by Type

### Sanity Suite (run first — ~5 min)

Minimum tests to confirm the system works:

| ID | Description |
|---|---|
| HL-P01 | Health check |
| CP-P01 | Create CARD payment |
| CP-P02 | Create UPI payment |
| FP-P01 | Fetch payment |
| CP-N01 | Missing idempotency header |
| CP-N03 | Invalid amount |
| FP-N01 | Payment not found |

```bash
# Quick sanity script
curl -s http://localhost:8080/api/v1/payments/health

curl -s -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: sanity-card-001" \
  -d '{"amount": 99.99, "currency": "USD", "paymentMethod": "CARD"}'

curl -s -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: sanity-upi-001" \
  -d '{"amount": 500.00, "currency": "INR", "paymentMethod": "UPI"}'
```

### Regression Suite (run on every code change)

```bash
mvn test
```

Covers: `RoutingEngineTest`, `PaymentOrchestrationServiceTest`, `PaymentControllerTest`

Manual regression additions:

| ID | Description |
|---|---|
| CP-P03 | Idempotent replay |
| CP-P05 | Retry after transient failure |
| CP-P06 | Failover |
| CP-P07 | Hard decline |
| RF-P01 – RF-P03 | Retry/failover policy |
| ID-P01 | Cache hit |

### Integration Suite (run before release — ~15 min)

Requires running app + Docker infrastructure:

| ID | Description |
|---|---|
| CP-P04, CP-P08, CP-P09 | End-to-end create + fetch |
| CP-N09 | Concurrent idempotency |
| CP-N11, CP-N12 | Infrastructure failure |
| HL-P02 | Full stack startup |
| PERF-01 – PERF-04 | Performance scenarios |

---

## Manual Test Commands

**Create CARD payment:**

```bash
curl -i -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: manual-card-001" \
  -d '{"amount": 99.99, "currency": "USD", "paymentMethod": "CARD"}'
```

**Create UPI payment:**

```bash
curl -i -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: manual-upi-001" \
  -d '{"amount": 500.00, "currency": "INR", "paymentMethod": "UPI"}'
```

**Fetch payment:**

```bash
curl -i http://localhost:8080/api/v1/payments/{paymentId}
```

**Simulate provider failures** (set in `application.yml`, restart app):

```yaml
payment:
  provider-a:
    failure-rate: 0.8
  provider-b:
    failure-rate: 0.0
```

**Measure latency:**

```bash
curl -w "\nTotal: %{time_total}s\n" -o /dev/null -s \
  -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: perf-test-001" \
  -d '{"amount": 100.00, "currency": "USD", "paymentMethod": "CARD"}'
```

---

## Test Coverage Summary

| Classification | Total cases | Automated | Manual |
|---|---|---|---|
| Sanity | 12 | 4 | 8 |
| Regression | 24 | 11 | 13 |
| Integration | 18 | 0 | 18 |
| **Total** | **54** | **15** | **39** |

---

## Related Documents

- [DOCUMENTATION.md](DOCUMENTATION.md) — requirements, integration points, performance metrics
- [README.md](README.md) — setup and quick start
