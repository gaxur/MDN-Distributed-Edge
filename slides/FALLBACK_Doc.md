# Fallback Pattern - Guide

## What Fallback Means

Fallback answers this question:

```text
If the real dependency response is unavailable, what safe response do we return?
```

It is not usually triggered by itself. It is the recovery action used by other patterns:

```text
Retry exhausted        -> fallback
CircuitBreaker OPEN    -> fallback
Bulkhead full          -> fallback
TimeLimiter timeout    -> fallback
```

The goal is graceful degradation:

```text
product-service fails
        |
        v
order-service returns a safe response
        |
        v
user does not receive a raw HTTP 500
```

---

## Fallbacks In This Project

### 1. Product List Cache Fallback

Endpoint:

```http
GET /orders/products
```

Method:

```text
ProductServiceFacade#getAllProducts()
```

Fallback:

```java
public List<ProductDTO> circuitFallbackAll(Throwable t) {
    return lastKnownProducts.isEmpty()
        ? List.of(ProductDTO.unavailable("unknown"))
        : lastKnownProducts;
}
```

Behavior:

```text
If product-service is healthy:
  fetch products
  update lastKnownProducts cache

If product-service fails:
  return lastKnownProducts

If cache is empty:
  return ProductDTO.unavailable("unknown")
```

This is visible in:

```bash
./code/scripts/test-retry.sh
./code/scripts/test-circuit-breaker.sh
```

Expected log:

```text
CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list.
```

Important: the HTTP response can still be `200 OK`. That is expected because fallback returns useful degraded data.

---

### 2. Product Placeholder Fallback

Endpoint:

```http
POST /orders
```

Method:

```text
ProductServiceFacade#getProduct(id)
```

Fallback result:

```java
ProductDTO.unavailable(id)
```

That placeholder has:

```text
available = false
price = 0
name = Product Temporarily Unavailable
```

Then `OrderService` creates the order as:

```text
status = PENDING_PRODUCT_INFO
```

This is visible in:

```bash
./code/scripts/test-timeout.sh
./code/scripts/test-bulkhead.sh
```

---

## Fallback By Pattern

### Retry Exhausted

In `test-retry.sh`:

```text
Attempt 1 -> HTTP 500
wait 500ms
Attempt 2 -> HTTP 500
wait 1000ms
Attempt 3 -> HTTP 500
Retry exhausted
Fallback returns cached product list
```

Key logs:

```text
Retry [productService] exhausted all 3 attempts.
CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list.
```

---

### CircuitBreaker OPEN

In `test-circuit-breaker.sh`:

```text
product-service fails enough times
CircuitBreaker opens
new calls are rejected immediately
Fallback returns cached product list
```

Key logs:

```text
CircuitBreaker [productService] OPEN - call rejected immediately
CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list.
```

This is different from Retry: once the circuit is OPEN, order-service does not even call product-service.

---

### TimeLimiter Timeout

In `test-timeout.sh`:

```text
product-service slow mode = 5s
TimeLimiter timeout = 3s
order-service stops waiting after about 3s
Fallback returns ProductDTO.unavailable(id)
Order becomes PENDING_PRODUCT_INFO
```

Key logs:

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline.
Order created: ..., status=PENDING_PRODUCT_INFO
```

---

### Bulkhead Full

In `test-bulkhead.sh`:

```text
max-concurrent-calls = 5
10 concurrent orders arrive
5 enter
5 are rejected after 100ms
Fallback returns ProductDTO.unavailable(id)
```

Key logs:

```text
BULKHEAD FULL: Too many concurrent calls to product-service (max 5).
Order created: ..., status=PENDING_PRODUCT_INFO
```

---

## Why Fallback Is Useful

Fallback lets the system continue with partial functionality:

| Failure | Without fallback | With fallback |
|---------|------------------|---------------|
| Product list fails | user gets error | user sees cached products |
| Product lookup times out | order fails | order is queued as pending |
| Bulkhead is full | request fails hard | order is created pending |
| Circuit is open | repeated slow failure | instant cached response |

Fallback should be safe, honest, and easy to detect.

In this project:

```text
cached product list        -> may be stale, but useful
PENDING_PRODUCT_INFO order -> explicit degraded status
```

---

## References

- [Retry guide](RETRY_SOLUTION.md)
- [CircuitBreaker guide](CIRCUITBREAKER_SOLUTION.md)
- [Bulkhead guide](slides/BULKHEAD_SOLUTION.md)
- [ProductServiceFacade](code/order-service/src/main/java/com/example/order/service/ProductServiceFacade.java)
