# CircuitBreaker Pattern - Guide

## What CircuitBreaker Means

CircuitBreaker answers this question:

```text
If a downstream service is failing, should we keep calling it repeatedly?
```

It protects by rejecting calls when a service is unhealthy:

```text
product-service is failing
        |
        v
CircuitBreaker opens
        |
        v
new calls are rejected immediately (fail-fast)
        |
        v
no wasted resources on a broken service
```

The goal is fast failure and quick recovery:

```text
CLOSED (healthy)     -> calls proceed normally
OPEN (unhealthy)     -> calls rejected immediately (fail-fast)
HALF_OPEN (testing)  -> a few test calls allowed
         |
         |-- test calls succeed -> CLOSED
         |-- test calls fail -> OPEN
```

---

## Circuit Breakers In This Project

### Product Service Health Monitoring

Endpoint:

```http
GET /orders/products
```

Method:

```text
ProductServiceFacade#getAllProducts()
```

Configuration:

```yaml
resilience4j:
  circuitbreaker:
    instances:
      productService:
        sliding-window-type: COUNT_BASED
        sliding-window-size: 5
        failure-rate-threshold: 50
        slow-call-rate-threshold: 80
        slow-call-duration-threshold: 3s
        wait-duration-in-open-state: 500ms
        permitted-number-of-calls-in-half-open-state: 3
        automatic-transition-from-open-to-half-open-enabled: false
        record-exceptions:
          - java.lang.Exception
```

Behavior:

```text
Circuit CLOSED (normal operation):
  Calls proceed to product-service
  Circuit tracks last 5 calls
  If 50%+ fail: circuit opens
  
Circuit OPEN (service is broken):
  New calls rejected immediately
  Fallback returns cached products
  No calls reach product-service
  
After 500ms wait:
  Circuit moves to HALF_OPEN
  Next incoming call is allowed (test call)
  
Circuit HALF_OPEN (recovery testing):
  Up to 3 test calls allowed
  If all 3 succeed: circuit closes
  If any fails: circuit opens again
```

This is visible in:

```bash
./code/scripts/test-circuit-breaker.sh
```

Expected logs:

```text
CircuitBreaker [productService]: CLOSED -> OPEN
CircuitBreaker [productService] OPEN - call rejected immediately (fail-fast)
CircuitBreaker [productService]: OPEN -> HALF_OPEN
CircuitBreaker [productService]: HALF_OPEN -> CLOSED
```

Important: The CircuitBreaker uses a sliding window of the last 5 calls. Failure rate must be > 50% to open. After opening, it waits 500ms before allowing recovery tests.

---

## CircuitBreaker States

### State 1: CLOSED (Normal Operation)

The circuit allows normal call flow:

```text
Product-service is healthy
        |
        v
CircuitBreaker is CLOSED
        |
        v
Calls proceed normally
        |
        v
Last 5 calls are tracked
If 50%+ fail: transition to OPEN
```

Key logs:

```text
NORMAL MODE: Responding normally
CircuitBreaker [productService] call succeeded
```

### State 2: OPEN (Service Broken)

The circuit rejects calls immediately:

```text
Failure rate exceeds 50%
        |
        v
CircuitBreaker transitions CLOSED -> OPEN
        |
        v
New calls are rejected instantly
Fallback returns cached products
        |
        v
No HTTP requests reach product-service
```

Key logs:

```text
CircuitBreaker [productService]: CLOSED -> OPEN
CircuitBreaker [productService] OPEN - call rejected immediately (fail-fast)
CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list.
```

**Critical**: Requests fail fast without reaching the broken service.

### State 3: HALF_OPEN (Recovery Testing)

After the wait duration, the circuit allows test calls:

```text
OPEN state timer expires (500ms)
        |
        v
Next incoming call triggers transition
        |
        v
CircuitBreaker moves to HALF_OPEN
        |
        v
Up to 3 test calls proceed
        |
        |-- all 3 succeed -> CLOSED
        |-- any fails -> OPEN
```

Key logs:

```text
CircuitBreaker [productService]: OPEN -> HALF_OPEN
CircuitBreaker [productService] call succeeded
CircuitBreaker [productService]: HALF_OPEN -> CLOSED
```

---

## Implementation Details

In `ProductServiceFacade.java`:

```java
@CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackAll")
@Retry(name = "productService")
public List<ProductDTO> getAllProducts() {
    log.info("-> Calling product-service for all products");

    List<ProductDTO> products = productHttpClient.findAll();
    lastKnownProducts = products;

    return products;
}
```

Fallback when circuit is OPEN:

```java
public List<ProductDTO> circuitFallbackAll(Throwable t) {
    return lastKnownProducts.isEmpty()
        ? List.of(ProductDTO.unavailable("unknown"))
        : lastKnownProducts;
}
```

---

## How test-circuit-breaker.sh Works

The script is `code/scripts/test-circuit-breaker.sh`.

### Overview: Failure Rate Through All Phases


| Moment | State | Window Calls | Failure Rate |
|---------|--------|-------------------|--------------|
| Phase 1 | CLOSED | 1 success | -1 (insufficient data) |
| Phase 2 | CLOSED → OPEN | 4 errors + 1 success = 5 | 80% (opens) |
| Phase 3 | OPEN | 0 (fast rejected) | 80% (keeps) |
| Phase 4 | OPEN → HALF_OPEN | 3 successfully calls | - |
| Phase 5 | HALF_OPEN → CLOSED | Window reset | -1 (3 new calls < 5) |

**Note** : Resilience4j returns `-1` when there are fewer than 5 calls in the sliding window (sliding-window-size: 5). This indicates "insufficient data to calculate percentage". After the circuit closes in HALF_OPEN, it resets the window, which is why it shows `-1` with only 3 new calls.

This can be seen in the logs using :

```bash
curl http://localhost:8080/actuator/metrics/resilience4j.circuitbreaker.failure.rate
```

### Phase 1: Start Healthy

```bash
curl -s "$ORDER_URL/orders/products"
```

Product-service is healthy.

Expected logs:

```text
ProductService: NORMAL MODE
CircuitBreaker [productService] call succeeded
```

Result:

- One successful call fills the sliding window
- Circuit remains `CLOSED`

### Phase 2: Force Failures

```bash
curl -s -X POST "$PRODUCT_URL/admin/mode/error"

for i in {1..4}; do
    curl -s "$ORDER_URL/orders/products"
done
```

Product-service now returns HTTP 500.

Expected logs:

```text
ERROR MODE: Throwing HTTP 500 Internal Server Error
CircuitBreaker [productService] error recorded
```

After 4 failures:

```text
Sliding window: 1 success + 4 failures = 5 calls
Failure rate: 80% (exceeds 50% threshold)
```

Result:

```text
CircuitBreaker [productService]: CLOSED -> OPEN
```

### Phase 3: Observe Fail-Fast

```bash
for i in {1..2}; do
    curl -s "$ORDER_URL/orders/products"
done
```

Expected logs:

```text
CircuitBreaker [productService] OPEN - call rejected immediately (fail-fast)
CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list.
```

Key observation:

- No HTTP requests reach product-service
- Calls fail instantly (~1ms)
- Fallback returns cached data
- User gets HTTP 200 with degraded data

### Phase 4: Wait for Recovery Window

```bash
sleep 1
```

Config specifies:

```yaml
wait-duration-in-open-state: 500ms
```

Waiting 1 second is longer than 500ms, so the recovery window opens.

Important:

```yaml
automatic-transition-from-open-to-half-open-enabled: false
```

The circuit does NOT move to `HALF_OPEN` by itself. It waits for the next call to arrive.

### Phase 5: Restore Service

```bash
curl -s -X POST "$PRODUCT_URL/admin/mode/normal"
```

Product-service becomes healthy again.

Expected logs:

```text
Product service operational mode changed to: normal
```

### Phase 6: Recovery Test (HALF_OPEN)

```bash
for i in {1..3}; do
    curl -s "$ORDER_URL/orders/products"
done
```

First call triggers state change:

```text
CircuitBreaker [productService]: OPEN -> HALF_OPEN
```

Then up to 3 test calls proceed:

```text
CircuitBreaker [productService] call succeeded
CircuitBreaker [productService] call succeeded
CircuitBreaker [productService] call succeeded
```

After 3 successful test calls:

```text
CircuitBreaker [productService]: HALF_OPEN -> CLOSED
```

Result:

- Circuit is now `CLOSED`
- Normal operation resumes
- Future calls proceed normally

---

## Why The Response Can Still Be 200

When the circuit is `OPEN`, the fallback returns cached products:

```java
public List<ProductDTO> circuitFallbackAll(Throwable t) {
    return lastKnownProducts.isEmpty()
        ? List.of(ProductDTO.unavailable("unknown"))
        : lastKnownProducts;
}
```

So even though product-service is broken:

```text
CircuitBreaker OPEN
        |
        v
Call rejected immediately
        |
        v
Fallback executed
        |
        v
HTTP 200 with cached products
```

This is graceful degradation, not an error.

---

## Why CircuitBreaker Is Useful

CircuitBreaker prevents cascading failures:

| Scenario | Without circuit breaker | With circuit breaker |
|----------|-------------------------|----------------------|
| Service fails | all calls timeout slowly | calls fail fast immediately |
| Resource exhaustion | threads exhausted quickly | threads freed quickly |
| Recovery time | service takes longer to recover | service has breathing room |
| System resilience | cascading failure spreads | failure isolated |

CircuitBreaker is most effective when combined with **Retry** (for transient errors) and **Fallback** (for graceful degradation).

---

## Expected Timeline

```text
t=0ms
Circuit is CLOSED. Product-service is normal.
One successful call.

t=20ms
Product-service switches to ERROR mode.

t=40-100ms
Four calls fail with HTTP 500.
Circuit records errors (4 failures, 1 success = 80% failure rate).

t=100ms
Failure threshold exceeded (50%).
Circuit transitions CLOSED -> OPEN.

t=120ms
Two more calls arrive.
Circuit rejects them immediately (fail-fast).
No HTTP requests reach product-service.

t=1100ms
Script waits > wait-duration-in-open-state (500ms).
Product-service switches back to NORMAL.

t=1150ms
First call after wait arrives.
Circuit transitions OPEN -> HALF_OPEN.
Call proceeds (test call #1).

t=1160ms
Test call #2 proceeds.

t=1170ms
Test call #3 proceeds.

All 3 test calls succeed.
Circuit transitions HALF_OPEN -> CLOSED.

t=1180ms+
Circuit is CLOSED. Normal operation resumes.
```

---

## References

- [Test Script](../code/scripts/test-circuit-breaker.sh)
- [Order Service Configuration](../code/order-service/src/main/resources/application.yml)
- [ProductServiceFacade](../code/order-service/src/main/java/com/example/order/service/ProductServiceFacade.java)
- [Retry Guide](RETRY_Doc.md)
- [Fallback Guide](FALLBACK_Doc.md)
