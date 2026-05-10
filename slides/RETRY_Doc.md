# Retry Pattern - Guide

## What Retry Means

Retry answers this question:

```text
If a call fails transiently, how many times should we try again?
```

Retry is useful for:

```text
transient network hiccups     -> retry
downstream service momentary blip -> retry
overloaded service recovering      -> retry
```

The goal is to handle brief failures without escalating:

```text
product-service times out once
        |
        v
order-service retries the call
        |
        v
product-service recovers
        |
        v
call succeeds
```

---

## Retries In This Project

### Product List Retry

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
  retry:
    instances:
      productService:
        max-attempts: 3
        wait-duration: 500ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2
        retry-exceptions:
          - java.lang.RuntimeException
```

Behavior:

```text
If product-service fails with HTTP 500:
  Retry #1: wait 500ms, retry
  Retry #2: wait 1000ms (exponential), retry
  If still fails: exhausted
  Fallback returns cached products

Aspect order matters:
  CircuitBreaker -> Retry -> HTTP call
  (Retry handles transient failures first)
```

This is visible in:

```bash
./code/scripts/test-retry.sh
```

Expected log:

```text
Retry [productService] attempt #1 after error: Product service returned HTTP 500
Retry [productService] attempt #2 after error: Product service returned HTTP 500
Retry [productService] exhausted all 3 attempts. Last error: Product service returned HTTP 500
```

Important: The test shows `max-attempts: 3`, which means 3 total attempts (1 initial + 2 retries). Expected backoff is roughly `500ms + 1000ms = 1500ms`.

---

## Retry Scenarios

### Scenario 1: Transient Failure Recovery

In `test-retry.sh`:

```text
product-service fails with HTTP 500
        |
        v
order-service retries
Wait 500ms -> Attempt 2 -> HTTP 500
Wait 1000ms -> Attempt 3 -> HTTP 500
Retry exhausted
Fallback returns cached products
```

Key logs:

```text
Retry [productService] attempt #1 after error: Product service returned HTTP 500
Retry [productService] attempt #2 after error: Product service returned HTTP 500
Retry [productService] exhausted all 3 attempts.
```

Proof that Retry is working:

- Multiple `ERROR MODE` logs in product-service
- Request elapsed time includes backoff (~1500ms+)
- Fallback still returns HTTP 200 with cached data

---

### Implementation Details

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

The HTTP client throws a `RuntimeException` when product-service returns HTTP 500:

```java
if (response.statusCode() != 200) {
    throw new RuntimeException("Product service returned HTTP " + response.statusCode());
}
```

That exception triggers Retry to attempt again.

---

## How test-retry.sh Works

The script is `code/scripts/test-retry.sh`.

### Phase 1: Check Services

It verifies:

```text
order-service  -> /actuator/health
product-service -> /actuator/health
```

### Phase 2: Warm Up

The script sets product-service to `normal`, then calls `/orders/products` a few times.

Why:

- It fills the cache used by the fallback.
- It makes sure the circuit breaker is not already open.
- It keeps this test focused on Retry, not CircuitBreaker.

### Phase 3: Force Errors

```bash
curl -X POST "$PRODUCT_URL/admin/mode/error"
```

Now product-service returns HTTP 500 for every call.

### Phase 4: One User Request

```bash
curl "$ORDER_URL/orders/products"
```

This is one request from the user's point of view.

Internally, order-service calls product-service **3 times**:

```text
Attempt 1: HTTP GET product-service /products -> HTTP 500
Attempt 2: HTTP GET product-service /products -> HTTP 500
Attempt 3: HTTP GET product-service /products -> HTTP 500
Exhausted -> Fallback
```

### Phase 5: Result

The script prints:

```text
HTTP code from order-service: 200
Elapsed time:                 ~1500ms+
```

HTTP 200 is expected because the fallback returns cached products.

---

## Why The Response Can Still Be 200

`getAllProducts()` has a circuit breaker fallback:

```java
public List<ProductDTO> circuitFallbackAll(Throwable t) {
    return lastKnownProducts.isEmpty()
        ? List.of(ProductDTO.unavailable("unknown"))
        : lastKnownProducts;
}
```

So after Retry exhausts all attempts, the app degrades gracefully:

```text
Retry exhausted
CircuitBreaker/fallback layer handles the final error
order-service returns cached products
HTTP 200
```

This is not a bug—it is graceful degradation. The proof that Retry is working is:

- Retry logs show multiple attempts
- Elapsed time includes exponential backoff
- product-service logs show repeated HTTP 500 failures for one user request

---

## How Retry Relates To Other Patterns

Retry and CircuitBreaker work together on `getAllProducts()`:

The app config sets explicit aspect order:

```yaml
circuit-breaker-aspect-order: 1
retry-aspect-order: 2
```

Effective execution order:

```text
CircuitBreaker wraps
  Retry wraps
    HTTP call
```

In this demo:

- If CircuitBreaker is `CLOSED`: Retry gets to try the call multiple times.
- If CircuitBreaker is `OPEN`: Retry never runs because the call is rejected immediately.

The script warms the circuit first so it is `CLOSED` before forcing errors. That way, this test isolates the Retry pattern.

---

## Why Retry Is Useful

Retry lets transient failures recover without user impact:

| Failure | Without retry | With retry |
|---------|---------------|-----------|
| Network hiccup | user sees error | user waits 1.5s, succeeds |
| Service recovering | user sees error | user waits, succeeds |
| Overloaded service | user sees error | service recovers, succeeds |
| Permanent failure | user sees error | user sees error (after retries) |

Retry should be used for **idempotent** operations only. In this project, reading products is idempotent, so retrying is safe.

---

## Expected Timeline

```text
t=0ms
One user request arrives

t=0-100ms
Attempt 1: product-service returns HTTP 500

t=500ms
Circuit allows Retry #1
Attempt 2: product-service returns HTTP 500

t=1500ms
Circuit allows Retry #2
Attempt 3: product-service returns HTTP 500

t=1600ms
Retry exhausted
Fallback returns cached products
User receives response HTTP 200

Total elapsed: ~1600ms
```

---

## References

- [Test Script](../code/scripts/test-retry.sh)
- [Order Service Configuration](../code/order-service/src/main/resources/application.yml)
- [ProductServiceFacade](../code/order-service/src/main/java/com/example/order/service/ProductServiceFacade.java)
- [CircuitBreaker Guide](CIRCUITBREAKER_Doc.md)
- [Fallback Guide](FALLBACK_Doc.md)
