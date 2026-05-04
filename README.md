# order-service

A Spring Boot microservice for order management, demonstrating the **transactional outbox pattern** with Kafka integration.

## Tech stack

| Layer | Technology |
|---|---|
| Runtime | Java 17, Spring Boot 3.2 |
| Web | Spring MVC, Bean Validation |
| Persistence | Spring Data JPA, PostgreSQL |
| Messaging | Apache Kafka (spring-kafka) |
| Testing | JUnit 5, Mockito, @WebMvcTest, Testcontainers |
| Infra | Docker Compose, Kubernetes |

---

## Architecture: transactional outbox pattern

The core challenge in event-driven microservices: how do you atomically update the database **and** publish a Kafka event without risking data inconsistency?

**The problem with naive dual-write:**
```
1. Save order to DB        ✓
2. Publish to Kafka        ✗  (crash here → DB has order, Kafka doesn't)
```

**The outbox solution:**
```
Transaction 1 (atomic):
  1. Save order to `orders` table       ✓
  2. Save event to `outbox_events` table ✓

OutboxPoller (async, every 5s):
  3. Read unpublished events from outbox
  4. Publish to Kafka
  5. Mark event as published
```

This guarantees **at-least-once delivery** — if the poller crashes after publishing but before marking `publishedAt`, the event is re-published on the next poll. Consumers must be idempotent.

### Key files

```
src/main/java/com/example/orderservice/
├── entity/
│   ├── Order.java           # Main aggregate
│   ├── OrderItem.java       # Line items
│   ├── OrderStatus.java     # State machine enum
│   └── OutboxEvent.java     # Outbox table row (with pattern explanation)
├── service/
│   ├── OrderService.java    # Business logic + outbox writes (all @Transactional)
│   └── OutboxPoller.java    # @Scheduled poller → Kafka publisher
├── config/
│   └── KafkaConfig.java     # Idempotent producer, topic creation
└── controller/
    └── OrderController.java # REST endpoints
```

---

## Running locally

### Prerequisites
- Docker + Docker Compose
- Java 17
- Maven 3.8+

### Start infrastructure

```bash
docker-compose up -d
# Starts: PostgreSQL (5432), Kafka (9092), Kafka UI (8090)
```

Kafka UI: http://localhost:8090

### Run the service

```bash
./mvnw spring-boot:run
```

### Try it out

**Create an order:**
```bash
curl -X POST http://localhost:8080/api/v1/orders \
  -H "Content-Type: application/json" \
  -d '{
    "customerId": "cust-001",
    "currency": "DKK",
    "items": [
      {
        "productId": "PROD-42",
        "productName": "Bed Frame",
        "quantity": 1,
        "unitPrice": 1299.00
      }
    ]
  }'
```

**Get order:**
```bash
curl http://localhost:8080/api/v1/orders/{orderId}
```

**Update status (PENDING → CONFIRMED):**
```bash
curl -X PATCH http://localhost:8080/api/v1/orders/{orderId}/status \
  -H "Content-Type: application/json" \
  -d '{"status": "CONFIRMED"}'
```

**Cancel order:**
```bash
curl -X DELETE "http://localhost:8080/api/v1/orders/{orderId}?reason=Test+cancel"
```

Watch the Kafka `orders` topic at http://localhost:8090 — you'll see `OrderCreated` and `OrderStatusChanged` events appear within 5 seconds of each API call.

---

## Running tests

```bash
# Unit + slice tests (no Docker needed)
./mvnw test
```

---

## Order state machine

```
PENDING → CONFIRMED → PROCESSING → SHIPPED → DELIVERED
    ↘          ↘           ↘
                        CANCELLED
```

Invalid transitions throw `InvalidStatusTransitionException` (HTTP 409).

---

## Kafka events published

| Event | Trigger |
|---|---|
| `OrderCreated` | POST /orders |
| `OrderStatusChanged` | PATCH /orders/{id}/status |
| `OrderCancelled` | DELETE /orders/{id} |

All events use the `orderId` as the Kafka message key, ensuring ordering guarantees per order within a partition.

---

## Deployment (Kubernetes)

```bash
# Build image
docker build -t order-service:latest .

# Apply manifests
kubectl apply -f k8s-deployment.yml

# Create required secret
kubectl create secret generic order-service-secrets \
  --from-literal=db-url=jdbc:postgresql://postgres:5432/orderdb \
  --from-literal=db-username=postgres \
  --from-literal=db-password=your-password
```

Health probes are wired to Spring Boot Actuator:
- **Liveness**: `/actuator/health/liveness` — K8s restarts pod if unhealthy
- **Readiness**: `/actuator/health/readiness` — K8s removes pod from LB until ready

---

## Design decisions worth discussing

1. **Why outbox over Kafka transactions?** Kafka transactions require the producer to be long-lived and the consumer to read committed-only. The outbox pattern works with any DB and is simpler to operate.

2. **Why at-least-once?** Exactly-once would require distributed coordination. At-least-once with idempotent consumers is the pragmatic standard in e-commerce.

3. **Why `aggregateId` as the Kafka key?** Guarantees that all events for a given order land in the same partition, preserving order.

4. **Why `@Scheduled` polling vs CDC (Change Data Capture)?** CDC (Debezium) is more elegant but adds operational complexity. Polling is simpler and sufficient for moderate throughput.
