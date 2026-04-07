# M7 — Microservice Resiliency Patterns

> **Course:** Distributed Edge Programming  
> **Module:** M7 — Resiliency  
> **Repository:** [nbicocchi/learn-microservices](https://github.com/nbicocchi/learn-microservices/tree/main/modules/resiliency)  
> **Stack:** Java 21 · Spring Boot 3 · Resilience4j · Docker Compose

---

## Why This Module?

In distributed systems — especially in **edge-cloud continuum** scenarios — services communicate over unreliable networks. A single slow dependency can cascade and bring down your entire system.

This module focuses on **client-side resilience patterns**: how a service protects *itself* when the services it calls misbehave.

```
Without resiliency:          With resiliency:
                              
[A] → [B] ← fails           [A] → [B] ← fails
 ↓                             ↓  (Circuit Opens)
[A] hangs forever            [A] returns fallback instantly
     ↓                                ↓
[C] starves                  [C] keeps working normally
```

---

## Module Topics

| # | Pattern | Problem Solved |
|---|---------|---------------|
| 1 | **Timeout** | Prevent indefinite blocking |
| 2 | **Retry** | Handle transient failures |
| 3 | **Circuit Breaker** | Stop calling a failing service |
| 4 | **Fallback** | Graceful degradation |
| 5 | **Bulkhead** | Isolate concurrent resources |
| 6 | **Rate Limiter** | Protect from overload |

---

## 1. Timeout

### The Problem

Without timeouts, a thread waits forever for a response that may never come.

```
Thread pool: [T1][T2][T3][T4] — all blocked on slow B
New requests: rejected (no threads available)
→ Service A is effectively DOWN due to service B
```

### The Solution

Define a maximum wait time. If the call doesn't complete → fail fast.

```java
// Resilience4j TimeLimiter
TimeLimiterConfig config = TimeLimiterConfig.custom()
    .timeoutDuration(Duration.ofSeconds(2))
    .build();
```

### Spring Boot Configuration (application.yml)

```yaml
resilience4j:
  timelimiter:
    instances:
      productService:
        timeout-duration: 2s
        cancel-running-future: true
```

### Code Example

```java
@Service
public class OrderService {

    @TimeLimiter(name = "productService", fallbackMethod = "productFallback")
    public CompletableFuture<ProductDTO> getProduct(String id) {
        return CompletableFuture.supplyAsync(() -> productClient.findById(id));
    }

    public CompletableFuture<ProductDTO> productFallback(String id, Throwable t) {
        log.warn("Timeout calling product service for id={}: {}", id, t.getMessage());
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }
}
```

---

## 2. Retry

### The Problem

Transient failures (brief network glitches, momentary overloads) can cause unnecessary errors if we give up immediately.

### The Solution

Retry the call a configurable number of times, with optional backoff.

```
Attempt 1 → FAIL
wait 500ms
Attempt 2 → FAIL  
wait 1000ms  (exponential backoff)
Attempt 3 → SUCCESS ✓
```

### Configuration

```yaml
resilience4j:
  retry:
    instances:
      productService:
        max-attempts: 3
        wait-duration: 500ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2
        retry-exceptions:
          - java.net.ConnectException
          - feign.RetryableException
        ignore-exceptions:
          - com.example.exceptions.BusinessException
```

### Code Example

```java
@Retry(name = "productService", fallbackMethod = "productFallback")
public ProductDTO getProduct(String id) {
    log.info("Calling product service for id={}", id);
    return productClient.findById(id);
}

public ProductDTO productFallback(String id, Exception e) {
    log.error("All retries exhausted for product id={}", id);
    return ProductDTO.unavailable(id);
}
```

### ⚠️ Retry Gotchas

- **Idempotency**: Only retry idempotent operations (GET, but be careful with POST/PUT)
- **Retry storm**: If all clients retry simultaneously → amplified load on recovering service
- **Solution**: Add jitter to backoff delay

```java
// Jitter: randomize wait time to spread load
.waitDuration(Duration.ofMillis(500 + random.nextInt(500)))
```

---

## 3. Circuit Breaker

### The Problem

Retrying against a service that is completely down wastes resources and delays failure detection.

### The Solution: State Machine

```
         [success rate drops below threshold]
CLOSED ──────────────────────────────────────► OPEN
  ▲                                              │
  │  [success rate recovers]                    │ [wait-duration passes]
  │                                              ▼
HALF_OPEN ◄──────────────────────────────── OPEN
  │
  │ [test calls succeed]
  └──────────────────────────────────────► CLOSED
```

| State | Behavior |
|-------|----------|
| **CLOSED** | Normal operation. Counts successes/failures |
| **OPEN** | All calls rejected immediately (fail fast) |
| **HALF_OPEN** | Lets a limited number of test calls through |

### Configuration

```yaml
resilience4j:
  circuitbreaker:
    instances:
      productService:
        sliding-window-type: COUNT_BASED    # or TIME_BASED
        sliding-window-size: 10             # last 10 calls
        failure-rate-threshold: 50          # open if >50% fail
        slow-call-rate-threshold: 80        # also count slow calls
        slow-call-duration-threshold: 2s
        wait-duration-in-open-state: 10s
        permitted-number-of-calls-in-half-open-state: 3
        automatic-transition-from-open-to-half-open-enabled: true
```

### Code Example

```java
@CircuitBreaker(name = "productService", fallbackMethod = "productFallback")
public ProductDTO getProduct(String id) {
    return productClient.findById(id);
}

public ProductDTO productFallback(String id, CallNotPermittedException e) {
    // Circuit is OPEN — fail fast without calling downstream
    log.warn("Circuit OPEN for productService. Returning cached/default.");
    return cache.getOrDefault(id, ProductDTO.unavailable(id));
}

public ProductDTO productFallback(String id, Exception e) {
    // General fallback
    return ProductDTO.unavailable(id);
}
```

### Observing State Transitions

```java
@EventListener
public void onStateTransition(CircuitBreakerOnStateTransitionEvent event) {
    log.info("CircuitBreaker '{}': {} → {}",
        event.getCircuitBreakerName(),
        event.getStateTransition().getFromState(),
        event.getStateTransition().getToState());
}
```

---

## 4. Fallback

### The Problem

When all else fails, what do we return to the caller?

### Fallback Strategies

```
┌─────────────────────────────────────────────┐
│              Fallback Options               │
├─────────────────┬───────────────────────────┤
│ Cached response │ Return last known value   │
│ Default value   │ Return safe empty/default │
│ Static data     │ Return hardcoded response │
│ Alternative svc │ Try a secondary service   │
└─────────────────┴───────────────────────────┘
```

### Code Example — Multi-level Fallback

```java
// Primary: call live service
@CircuitBreaker(name = "productService", fallbackMethod = "fallbackFromCache")
public ProductDTO getProduct(String id) {
    return productClient.findById(id);
}

// Level 1: try cache
public ProductDTO fallbackFromCache(String id, Exception e) {
    return redisCache.get("product:" + id)
        .orElseGet(() -> fallbackDefault(id, e));
}

// Level 2: return safe default
public ProductDTO fallbackDefault(String id, Exception e) {
    return new ProductDTO(id, "Product Unavailable", BigDecimal.ZERO, false);
}
```

---

## 5. Bulkhead

### The Problem

A single slow service can exhaust all threads in your application, starving other, healthy operations.

```
Thread pool (size=10):
[P1][P2][P3][P4][P5][P6][P7][P8][P9][P10]
 ←──── all blocked on slow Product Service ────→
→ Inventory calls: REJECTED (no threads left!)
```

### The Solution: Separate Thread Pools

```
Bulkhead "productService":  [T1][T2][T3]  ← max 3 threads
Bulkhead "inventoryService":[T4][T5]      ← max 2 threads  
Remaining pool:             [T6]...[T10]  ← always available
```

### Two Types of Bulkhead in Resilience4j

**1. Semaphore Bulkhead** — limits concurrent calls (same thread pool)

```yaml
resilience4j:
  bulkhead:
    instances:
      productService:
        max-concurrent-calls: 5
        max-wait-duration: 100ms
```

**2. Thread Pool Bulkhead** — dedicated thread pool per service

```yaml
resilience4j:
  thread-pool-bulkhead:
    instances:
      productService:
        max-thread-pool-size: 3
        core-thread-pool-size: 2
        queue-capacity: 10
```

### Code Example

```java
@Bulkhead(name = "productService", 
          type = Bulkhead.Type.THREADPOOL,
          fallbackMethod = "bulkheadFallback")
@CircuitBreaker(name = "productService")
public CompletableFuture<ProductDTO> getProduct(String id) {
    return CompletableFuture.supplyAsync(() -> productClient.findById(id));
}

public CompletableFuture<ProductDTO> bulkheadFallback(String id, BulkheadFullException e) {
    log.warn("Bulkhead full for productService — id={}", id);
    return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
}
```

---

## 6. Rate Limiter

### The Problem

Clients can overwhelm a service with requests, even unintentionally. In edge deployments, upstream rate-limiting from cloud providers can also apply.

### The Solution

Limit the number of calls a client can make in a given time window.

```
Rate limit: 10 requests / 1 second

t=0ms:   req1  ✓
t=100ms: req2  ✓
...
t=900ms: req10 ✓
t=950ms: req11 ✗ → RequestNotPermitted
```

### Configuration

```yaml
resilience4j:
  ratelimiter:
    instances:
      productService:
        limit-for-period: 10        # max calls per refresh period
        limit-refresh-period: 1s    # sliding window
        timeout-duration: 250ms     # how long to wait for permission
```

### Code Example

```java
@RateLimiter(name = "productService", fallbackMethod = "rateLimitFallback")
public List<ProductDTO> getAllProducts() {
    return productClient.findAll();
}

public List<ProductDTO> rateLimitFallback(RequestNotPermittedException e) {
    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
        "Rate limit exceeded. Please try again later.");
}
```

---

## Pattern Combination & Ordering

Resilience4j applies decorators in this order (outermost to innermost):

```
Request
  │
  ▼
[RateLimiter]   ← reject if over limit
  │
  ▼
[CircuitBreaker] ← reject if circuit is OPEN  
  │
  ▼
[Bulkhead]      ← reject if too many concurrent calls
  │
  ▼
[TimeLimiter]   ← cancel if taking too long
  │
  ▼
[Retry]         ← retry on failure
  │
  ▼
Actual HTTP Call
```

### Recommended Combination

```java
@RateLimiter(name = "productService")
@CircuitBreaker(name = "productService", fallbackMethod = "fallback")
@Bulkhead(name = "productService", type = Type.THREADPOOL)
@TimeLimiter(name = "productService")
@Retry(name = "productService")
public CompletableFuture<ProductDTO> getProduct(String id) {
    return CompletableFuture.supplyAsync(() -> productClient.findById(id));
}
```

---

## Demo Architecture

The hands-on demo uses three services:

```
┌──────────────┐    REST     ┌──────────────────┐
│ order-service│────────────►│  product-service  │
│              │             │  (can be degraded)│
│  Resilience4j│             └──────────────────┘
│  decorators  │
└──────────────┘
       │
       │ metrics
       ▼
┌──────────────┐
│   Actuator   │  ← /actuator/health
│   Endpoint   │     circuit breaker state visible here
└──────────────┘
```

Run with:
```bash
cd code/
docker compose up --build
```

Then execute the test scenarios:
```bash
./scripts/test-circuit-breaker.sh
./scripts/test-retry.sh
./scripts/test-bulkhead.sh
```

---

## Key Takeaways

1. **Timeout first**: Every remote call must have a timeout. No exceptions.
2. **Retry only idempotent ops**: Never blindly retry POST/PUT without checking.
3. **Circuit Breaker = system-wide awareness**: One broken service shouldn't cascade.
4. **Fallback = user experience**: Degrade gracefully; partial data > error page.
5. **Bulkhead = blast radius control**: Isolate failures to one thread pool.
6. **Rate Limiter = mutual protection**: Protect both yourself and downstream services.

---

## References

- [Resilience4j Documentation](https://resilience4j.readme.io/)
- [Spring Boot Resilience4j Starter](https://github.com/resilience4j/resilience4j-spring-boot3-demo)
- [Release It! — Nygard (2018)](https://pragprog.com/titles/mnee2/release-it-second-edition/)
- [Microservices Patterns — Richardson (2018)](https://www.manning.com/books/microservices-patterns)
- [M7 Repository Module](https://github.com/nbicocchi/learn-microservices/tree/main/modules/resiliency)
