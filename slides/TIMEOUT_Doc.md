# TimeLimiter / Timeout Pattern - Guide

## What Timeout Means

Timeout answers this question:

```text
How long am I willing to wait for a remote dependency?
```

In this project:

```yaml
resilience4j:
  timelimiter:
    instances:
      productService:
        timeout-duration: 3s
        cancel-running-future: true
```

`product-service` slow mode sleeps for `5s`.

So the expected behavior is:

```text
product-service needs 5s
order-service waits only 3s
TimeLimiter triggers fallback
order is created as PENDING_PRODUCT_INFO
```

---

## Endpoint Used

The timeout test uses:

```http
POST /orders
```

Flow:

```text
POST /orders
  -> OrderService#createOrder()
  -> ProductServiceFacade#getProduct(id)
  -> @TimeLimiter
  -> GET product-service /products/{id}
```

`GET /orders/products` is not the right endpoint for this timeout demo because it uses `getAllProducts()`, which does not have `@TimeLimiter`.

---

## Implementation

In `ProductServiceFacade.java`:

```java
@CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackProduct")
@Bulkhead(name = "productService", fallbackMethod = "bulkheadFallbackProduct")
@TimeLimiter(name = "productService", fallbackMethod = "timeoutFallbackProduct")
@Retry(name = "productService")
public CompletableFuture<ProductDTO> getProduct(String id) {
    return CompletableFuture.supplyAsync(() -> productHttpClient.findById(id));
}
```

Fallback:

```java
public CompletableFuture<ProductDTO> timeoutFallbackProduct(String id, Throwable t) {
    return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
}
```

The order service then creates:

```text
status = PENDING_PRODUCT_INFO
```

---

## Test Script

Run:

```bash
./code/scripts/test-timeout.sh
```

The script:

1. Checks both services are running.
2. Sets product-service to `normal`.
3. Warms the circuit breaker.
4. Sets product-service to `slow`.
5. Creates one order through `POST /orders`.
6. Measures elapsed time.

Expected result:

```text
HTTP code:    200
Elapsed time: about 3000ms
Order status: PENDING_PRODUCT_INFO
```

---

## Expected Logs

In `product-service`:

```text
SLOW MODE: Adding 5-second delay to simulate slow response
```

In `order-service`:

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline.
Order created: ..., status=PENDING_PRODUCT_INFO
```

The original product-service HTTP call may still finish later in logs. That is okay: the user already received the fallback response at about 3 seconds.

---

## Relationship With Bulkhead

`test-bulkhead.sh` also shows Timeout because it sets product-service to `slow` to keep calls occupied.

Difference:

| Script | Main pattern | What happens |
|--------|--------------|--------------|
| `test-timeout.sh` | TimeLimiter | 1 admitted call times out |
| `test-bulkhead.sh` | Bulkhead | 5 admitted calls time out, 5 extra calls are rejected fast |

---

## References:

- [Test Script](../code/scripts/test-timeout.sh)
- [Order Service Configuration](../code/order-service/src/main/resources/application.yml)
- [ProductServiceFacade](../code/order-service/src/main/java/com/example/order/service/ProductServiceFacade.java)