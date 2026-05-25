# Payment Orchestrator

Production-style payment orchestration backend built with **Java 21** and **Spring Boot 3.3**.

## Features

- Create Payment API with idempotency
- Fetch Payment API
- Routing engine (`CARD` → Provider A, `UPI` → Provider B)
- Retry and failover for transient provider failures
- Payment status tracking (`PENDING`, `PROCESSING`, `SUCCEEDED`, `FAILED`)
- PostgreSQL persistence and Redis idempotency store

## Architecture

```
Client
  ↓
Controller Layer          (PaymentController)
  ↓
Service Layer             (PaymentOrchestrationService)
  ↓
Routing Engine            (RoutingEngine)
  ↓
Provider Connectors       (ProviderAConnector, ProviderBConnector)
  ↓
Persistence Layer         (PostgreSQL via JPA)
  ↓
Idempotency Store         (Redis)
```

See [DOCUMENTATION.md](DOCUMENTATION.md) for full design details and [TEST_CASES.md](TEST_CASES.md) for manual and automated test scenarios.

## Prerequisites

- Java 21+
- Maven 3.9+
- Docker (for PostgreSQL and Redis)

## Run Locally

1. Start infrastructure:

```bash
docker compose up -d
```

2. Start the application:

```bash
mvn spring-boot:run
```

3. Health check:

```bash
curl http://localhost:8080/api/v1/payments/health
```

## Example API Calls

Create a CARD payment:

```bash
curl -X POST http://localhost:8080/api/v1/payments \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: order-1001-card" \
  -d '{
    "amount": 150.00,
    "currency": "USD",
    "paymentMethod": "CARD"
  }'
```

Fetch payment status:

```bash
curl http://localhost:8080/api/v1/payments/{paymentId}
```

## Run Tests

```bash
mvn test
```

## Configuration

Key settings in `src/main/resources/application.yml`:

| Property | Default | Description |
|---|---|---|
| `payment.orchestration.max-retries` | `3` | Retry attempts per provider |
| `payment.orchestration.retry-delay-ms` | `100` | Delay between retries |
| `payment.orchestration.failover-enabled` | `true` | Enable CARD failover A → B |
| `payment.idempotency.ttl-hours` | `24` | Redis idempotency TTL |
| `payment.provider-a.failure-rate` | `0.0` | Simulated failure rate for Provider A |
| `payment.provider-b.failure-rate` | `0.0` | Simulated failure rate for Provider B |

## Project Structure

```
src/main/java/com/yuno/payment/
├── controller/      REST API and exception handling
├── service/         Orchestration and idempotency
├── routing/         Payment method routing
├── provider/        PSP connector implementations
├── domain/          Entities and enums
├── repository/      JPA repositories
├── dto/             Request/response models
├── config/          Application properties
└── exception/       Domain exceptions
```

## Documentation

- [DOCUMENTATION.md](DOCUMENTATION.md) — functional/non-functional requirements, integration points, I/O parameters, performance metrics, vibe coding prompts
- [TEST_CASES.md](TEST_CASES.md) — 54 test scenarios classified as Sanity, Regression, and Integration
