# Bulkhead Pattern - Guide

## What Bulkhead Means

Bulkhead answers this question:

```text
How many concurrent calls should be allowed to a dependency?
```

It isolates resources to prevent cascade failures:

```text
10 concurrent requests arrive
        |
        v
Bulkhead allows only 5 into the protected section
        |
        |-- 5 requests get in (admitted)
        |       |
        |       v
        |       product-service is slow
        |
        |-- 5 requests wait/rejected (rejected)
                |
                v
            Requests return quickly or wait briefly
```

The goal is to prevent one slow dependency from exhausting all resources:

```text
product-service is slow
        |
        v
order-service limits concurrent calls
        |
        v
other orders are not blocked forever
```

---

## Bulkheads In This Project

### Concurrent Order Creation

Endpoint:

```http
POST /orders
```

Method:

```text
ProductServiceFacade#getProduct(id)
```

Configuration:

```yaml
resilience4j:
  bulkhead:
    instances:
      productService:
        max-concurrent-calls: 5
        max-wait-duration: 100ms

  timelimiter:
    instances:
      productService:
        timeout-duration: 3s
```

Behavior:

```text
If 10 concurrent POST /orders arrive:
  5 enter the bulkhead immediately (admitted)
  5 wait up to 100ms for a slot
  
If a slot opens:
  waiting request enters
  
If no slot opens after 100ms:
  request is rejected by Bulkhead fallback
  Order created with status PENDING_PRODUCT_INFO

Admitted requests that take too long (>3s):
  TimeLimiter cuts the call
  Order created with status PENDING_PRODUCT_INFO
```

This is visible in:

```bash
./code/scripts/test-bulkhead.sh
```

Expected logs:

```text
BULKHEAD FULL: Too many concurrent calls to product-service (max 5).
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline.
```

Important: This test shows **Bulkhead + TimeLimiter** together. The Bulkhead rejects calls quickly, and TimeLimiter protects admitted calls from hanging.

---

## Bulkhead Scenarios

### Scenario 1: Rejection When Full

In `test-bulkhead.sh`:

```text
10 concurrent POST /orders arrive
        |
        v
5 enter bulkhead (max-concurrent-calls: 5)
        |
        v
5 wait up to 100ms (max-wait-duration: 100ms)
        |
        v
no slot opens in time
        |
        v
Bulkhead rejects: BULKHEAD_FAST
Order created with status PENDING_PRODUCT_INFO
```

Key logs:

```text
BULKHEAD FULL: Too many concurrent calls to product-service (max 5).
```

Expected behavior:

- 5 requests rejected quickly (~100ms)
- These orders are created immediately
- Status is `PENDING_PRODUCT_INFO`

---

### Scenario 2: Timeout When Admitted

Requests that enter the bulkhead but exceed TimeLimiter:

```text
5 requests admitted to bulkhead
        |
        v
product-service is slow (5s)
        |
        v
TimeLimiter timeout = 3s
        |
        v
Call cut after 3 seconds
Order created with status PENDING_PRODUCT_INFO
```

Key logs:

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline.
```

Expected behavior:

- 5 requests enter the bulkhead
- Each waits ~3 seconds for TimeLimiter to cut
- These orders also have status `PENDING_PRODUCT_INFO`

---

### Implementation Details

In `ProductServiceFacade.java`:

```java
@CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackProduct")
@Bulkhead(name = "productService", fallbackMethod = "bulkheadFallbackProduct")
@TimeLimiter(name = "productService", fallbackMethod = "timeoutFallbackProduct")
@Retry(name = "productService")
public CompletableFuture<ProductDTO> getProduct(String id) {
    log.info("-> Calling product-service for id={}", id);
    return CompletableFuture.supplyAsync(() -> productHttpClient.findById(id));
}
```

Bulkhead fallback (rejects quickly):

```java
public CompletableFuture<ProductDTO> bulkheadFallbackProduct(String id, Throwable t) {
    log.warn("BULKHEAD FULL: Too many concurrent calls to product-service (max 5).");
    return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
}
```

Timeout fallback (admitted but too slow):

```java
public CompletableFuture<ProductDTO> timeoutFallbackProduct(String id, Throwable t) {
    log.warn("TIMEOUT: product-service call for id={} exceeded 3-second deadline.", id);
    return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
}
```

---

## How test-bulkhead.sh Works

The script is `code/scripts/test-bulkhead.sh`.

### Configuration

```bash
BULKHEAD_LIMIT=5
TOTAL_REQUESTS=10
```

### Phase 1: Check Services

Verifies both order-service and product-service are running.

### Phase 2: Warm Up

Sets product-service to `normal` and makes a few successful calls.

Why:

- Prevents circuit breaker state noise
- Focuses test on Bulkhead behavior

### Phase 3: Enable Slow Mode

```bash
curl -X POST "$PRODUCT_URL/admin/mode/slow"
```

Now product-service takes `5s` per request.

### Phase 4: Send Concurrent Requests

```bash
10 concurrent POST /orders
```

### Phase 5: Classify Results

Responses are classified by elapsed time:

```text
< 1500ms -> BULKHEAD_FAST (rejected by Bulkhead)
>= 1500ms -> ADMITTED_TIMEOUT (admitted, then cut by TimeLimiter)
```

Expected summary:

```text
Entered bulkhead:        5
Rejected fast:           5
HTTP errors:             0
```

---

## How To Read The Logs

### Bulkhead Rejection (Fast)

```text
BULKHEAD FULL: Too many concurrent calls to product-service (max 5).
CircuitBreaker [productService] call succeeded in 100ms
```

Means:

- The bulkhead had 5 calls in progress
- Request waited up to 100ms but no slot opened
- Bulkhead rejected it immediately
- Order created with `PENDING_PRODUCT_INFO`

### Timeout (Slow)

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline.
CircuitBreaker [productService] call succeeded in 3001ms
```

Means:

- This request was admitted into the bulkhead
- It reached product-service
- Product-service was slow (5s expected)
- TimeLimiter cut it after 3s
- Order created with `PENDING_PRODUCT_INFO`

### Circuit Breaker State Changes

```text
CircuitBreaker [productService]: CLOSED -> OPEN
```

This happens because the slow/timeout calls are recorded as slow calls by CircuitBreaker. For this Bulkhead demo, focus on the `BULKHEAD FULL` and `TIMEOUT` messages.

---

## Expected Timeline

```text
t=0ms
10 order requests arrive almost simultaneously

t=0-10ms
5 requests acquire bulkhead slots
5 requests enter the waiting queue

t=100ms
The waiting 5 requests cannot acquire a slot
Bulkhead rejects them quickly
5 responses sent with PENDING_PRODUCT_INFO

t=3000ms
The admitted 5 requests hit TimeLimiter deadline
They are cut by TimeLimiter
5 more responses sent with PENDING_PRODUCT_INFO

t=5000ms
Original product-service calls complete internally
User already received fallback responses
```

---

## Why Bulkhead Is Useful

Bulkhead prevents one slow dependency from consuming all resources:

| Scenario | Without bulkhead | With bulkhead |
|----------|------------------|---------------|
| Product-service slow | all 10 threads block | 5 admitted, 5 rejected fast |
| Resource exhaustion | other requests starve | other requests continue |
| Cascading failure | entire system slows | affected service isolated |
| System recovery | slow recovery | fast isolation helps recover |

Bulkhead should be used alongside **TimeLimiter** to protect both rejected and admitted calls.

---

## References

- [Test Script](../code/scripts/test-bulkhead.sh)
- [Order Service Configuration](../code/order-service/src/main/resources/application.yml)
- [ProductServiceFacade](../code/order-service/src/main/java/com/example/order/service/ProductServiceFacade.java)
- [TimeLimiter Pattern](TIMEOUT_SOLUTION.md)
- [Fallback Guide](FALLBACK_Doc.md)
