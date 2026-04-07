# M7 — Microservice Resiliency Patterns
## Distributed Edge Programming — Hands-on Module

> **Based on:** [nbicocchi/learn-microservices — M7 Resiliency](https://github.com/nbicocchi/learn-microservices/tree/main/modules/resiliency)  
> **Stack:** Java 21 · Spring Boot 3.2 · Resilience4j 2.1 · Docker Compose

---

## Why Resiliency?

In edge-cloud distributed systems, services fail. Networks partition. Dependencies slow down.
This module teaches **client-side resilience patterns** — how a service protects itself when what it depends on misbehaves.

Patterns covered:

| Pattern | What it prevents |
|---------|-----------------|
| **Timeout** | Threads blocked forever on slow calls |
| **Retry** | Giving up on transient failures |
| **Circuit Breaker** | Cascading failures across services |
| **Fallback** | Hard errors reaching the user |
| **Bulkhead** | One slow service starving all threads |
| **Rate Limiter** | Overloading downstream services |

---

## Project Structure

```
m7-resiliency/
├── slides/
│   └── M7-Resiliency.md          ← Full module presentation (Markdown)
│
└── code/
    ├── docker-compose.yml         ← Orchestrates both services
    ├── product-service/           ← The dependency (can simulate failures)
    │   ├── Dockerfile
    │   └── src/
    │       └── ...
    │           ├── ProductController.java   ← /admin/mode/{normal|slow|error}
    │           └── ProductService.java      ← Failure simulation logic
    │
    ├── order-service/             ← Applies ALL Resilience4j patterns
    │   ├── Dockerfile
    │   └── src/
    │       └── ...
    │           ├── ProductServiceFacade.java  ← ★ Core: all patterns stacked
    │           ├── ResilienceEventLogger.java ← Observable state transitions
    │           └── application.yml            ← All Resilience4j configuration
    │
    └── scripts/
        ├── run-demo.sh            ← Full interactive demo (all scenarios)
        ├── test-circuit-breaker.sh
        ├── test-retry.sh
        └── test-bulkhead.sh
```

---

## Quick Start

### Prerequisites

- Docker Desktop (or Docker + Docker Compose)
- `curl` and `bash` (for demo scripts)

### 1. Start the services

```bash
cd code/
docker compose up --build
```

Wait until you see both services started:
```
product-service  | Started ProductServiceApplication in 2.3s
order-service    | Started OrderServiceApplication in 3.1s
order-service    | ✅ Resilience4j event listeners registered
```

### 2. Open a second terminal for logs

```bash
# Follow order-service logs to observe resiliency events
docker compose logs -f order-service
```

### 3. Run the full demo

```bash
chmod +x scripts/*.sh
./scripts/run-demo.sh
```

Or run individual scenarios:

```bash
./scripts/test-circuit-breaker.sh   # Observe CLOSED → OPEN → HALF_OPEN → CLOSED
./scripts/test-retry.sh             # Watch 3 retry attempts with backoff
./scripts/test-bulkhead.sh          # Saturate concurrent call limit
```

---

## Key Endpoints

### order-service (port 8080)

| Method | URL | Description |
|--------|-----|-------------|
| GET | `/orders/products` | List products (resilient call) |
| POST | `/orders` | Create order `{"productId":"p1","quantity":2}` |
| GET | `/orders` | List all created orders |
| GET | `/actuator/health` | Health + circuit breaker state |

### product-service (port 8081)

| Method | URL | Description |
|--------|-----|-------------|
| GET | `/products` | List products |
| GET | `/products/{id}` | Get product by ID |
| POST | `/admin/mode/normal` | ✅ Normal responses |
| POST | `/admin/mode/slow` | ⏱ Add 5s delay (triggers timeout) |
| POST | `/admin/mode/error` | ❌ Return HTTP 500 (triggers retry/CB) |
| GET | `/admin/mode` | Show current mode |

---

## Observing Resilience4j

The `ResilienceEventLogger` attaches listeners to all Resilience4j components.
Look for these markers in `docker compose logs -f order-service`:

| Symbol | Pattern | Meaning |
|--------|---------|---------|
| `⏱` | TimeLimiter | Call timed out |
| `🔄` | Retry | Retry attempt |
| `💀` | Retry | All retries exhausted |
| `⚡` | Circuit Breaker | State transition or call rejected |
| `🚫` | Circuit Breaker | Call blocked (OPEN state) |
| `🚧` | Bulkhead | Semaphore full |
| `🚦` | Rate Limiter | Rate limit exceeded |

### Circuit Breaker state via Actuator

```bash
curl -s http://localhost:8080/actuator/health | python3 -m json.tool
```

Look for `circuitBreakers.productService.state`:
- `CLOSED` → normal operation
- `OPEN` → failing fast (no calls going through)
- `HALF_OPEN` → testing recovery

---

## Manual Curl Experiments

### Watch retry in action (single command):

```bash
# Set error mode, then make a call
curl -X POST http://localhost:8081/admin/mode/error
curl http://localhost:8080/orders/products
# Watch order-service logs for: 🔄 Retry attempt #1, #2, then 💀
```

### Trigger circuit breaker:

```bash
# 12 rapid failing calls will open the circuit
curl -X POST http://localhost:8081/admin/mode/error
for i in {1..12}; do curl -s http://localhost:8080/orders/products > /dev/null; done

# Check circuit state
curl -s http://localhost:8080/actuator/health | python3 -m json.tool | grep -A2 state
```

### Create orders with degraded service:

```bash
curl -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{"productId": "p3", "quantity": 1}'

# Returns order with status "PENDING_PRODUCT_INFO" when product-service is down
```

---

## Configuration Reference

All Resilience4j settings are in `order-service/src/main/resources/application.yml`:

```yaml
resilience4j:
  timelimiter.instances.productService:
    timeout-duration: 3s               # Cancel after 3s

  retry.instances.productService:
    max-attempts: 3                    # Try 3 times
    wait-duration: 500ms               # 500ms → 1s → 2s (exponential)

  circuitbreaker.instances.productService:
    sliding-window-size: 10            # Evaluate last 10 calls
    failure-rate-threshold: 50         # Open at 50% failure rate
    wait-duration-in-open-state: 10s   # Stay open for 10s

  bulkhead.instances.productService:
    max-concurrent-calls: 5            # Max 5 simultaneous calls

  ratelimiter.instances.productService:
    limit-for-period: 5                # 5 calls per second
```

Modify these values and rebuild to experiment with different thresholds.

---

## Learning Exercises

1. **Lower the CB threshold**: Change `failure-rate-threshold` to 30% — how many failures does it take to open now?

2. **Retry storm experiment**: Set `max-attempts` to 10 and observe how it amplifies load on product-service when it's partially down.

3. **Add jitter to retry**: Modify `ProductServiceFacade` to add random jitter to backoff — observe how it spreads the load.

4. **Implement Redis caching fallback**: Replace the in-memory `lastKnownProducts` cache with a Redis-backed cache that survives restarts.

5. **Observe metrics**: Add the Prometheus micrometer dependency and scrape `/actuator/prometheus` — graph circuit breaker state and call rates.

---

## References

- [Resilience4j Documentation](https://resilience4j.readme.io/docs/getting-started)
- [Spring Boot Resilience4j](https://resilience4j.readme.io/docs/getting-started-3)
- *Release It!* — Michael Nygard (2018) — Chapter 5: Stability Patterns
- *Microservices Patterns* — Chris Richardson (2018) — Chapter 3
- [learn-microservices M7](https://github.com/nbicocchi/learn-microservices/tree/main/modules/resiliency)
