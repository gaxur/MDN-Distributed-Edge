# Resiliency Overview

> **Module:** Resiliency in Microservices  
> **Stack:** Java 21, Spring Boot 3.2, Resilience4j 2.1, Docker Compose  
> **Services:** `order-service` protects its calls to `product-service`

---

## Principal Idea

In a distributed system, a dependency can:

- respond slowly,
- return HTTP 500,
- become saturated,
- recover after a few seconds,
- or be down for a while.

The resiliency consists in that **the calling service protects itself**.

In this project, `order-service` protects its calls to `product-service` using:

```text
Client
  |
  v
order-service
  |
  | remote call protected with Resilience4j
  v
product-service
```

`product-service` can simulate three modes:

```text
normal -> responds quickly
slow   -> takes 5s
error  -> returns HTTP 500
```

---

## Developed Patterns

| Pattern | What it prevents | Where it's visible |
|--------|-----------|-------------|
| **Retry** | giving up on transient failures | `test-retry.sh` |
| **CircuitBreaker** | keep calling a broken service | `test-circuit-breaker.sh` |
| **Fallback** | return raw errors to the user | all tests |
| **Bulkhead** | too many concurrent calls | `test-bulkhead.sh` |
| **TimeLimiter / Timeout** | waiting too long for a slow call | `test-timeout.sh` |

---

## Actual configuration

File:

```text
code/order-service/src/main/resources/application.yml
```

Relevant configuration:

```yaml
resilience4j:
  timelimiter:
    instances:
      productService:
        timeout-duration: 3s
        cancel-running-future: true

  retry:
    retry-aspect-order: 2
    instances:
      productService:
        max-attempts: 3
        wait-duration: 500ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2
        retry-exceptions:
          - java.lang.RuntimeException

  circuitbreaker:
    circuit-breaker-aspect-order: 1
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

  bulkhead:
    instances:
      productService:
        max-concurrent-calls: 5
        max-wait-duration: 100ms
```

---

## Decorators real order

In `getAllProducts()`:

```java
@CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackAll")
@Retry(name = "productService")
public List<ProductDTO> getAllProducts() { ... }
```

Effective order configured:

```text
CircuitBreaker -> Retry -> HTTP call
```

This is important because it means:

- Retry sees first the HTTP 500 and retries.
- If Retry exhausts all attempts, the final error rises to the CircuitBreaker.
- The CircuitBreaker registers that failure.
- The fallback returns cached products.

In `getProduct(id)`:

```java
@CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackProduct")
@Bulkhead(name = "productService", fallbackMethod = "bulkheadFallbackProduct")
@TimeLimiter(name = "productService", fallbackMethod = "timeoutFallbackProduct")
@Retry(name = "productService")
public CompletableFuture<ProductDTO> getProduct(String id) { ... }
```

Conceptual Flow:

```text
CircuitBreaker
  -> Bulkhead
      -> TimeLimiter
          -> Retry
              -> HTTP GET /products/{id}
```

---

## Endpoints that demonstrate each pattern

### Products List

```http
GET /orders/products
```

Calls to:

```text
ProductServiceFacade#getAllProducts()
```

Patterns visible:

```text
CircuitBreaker + Retry + Fallback cacheado
```

It is used in:

```text
test-retry.sh
test-circuit-breaker.sh
```

### Order Creation

```http
POST /orders
```

Calls to:

```text
OrderService#createOrder()
  -> ProductServiceFacade#getProduct(id)
```

Patterns visible:

```text
CircuitBreaker + Bulkhead + TimeLimiter + Retry + Fallback placeholder
```

It is used in:

```text
test-bulkhead.sh
```

---

# 1. **Retry**

## What Problem Does It Solve

Retry is useful for transient failures, such as:

- a HTTP 500 puntual,
- an inestable network,
- a starting service,
- a short-lived spike in traffic.

Without Retry:

```text
Try 1 -> HTTP 500
User receives error
```

With Retry:

```text
Try 1 -> HTTP 500
wait
Try 2 -> HTTP 500
wait more
Try 3 -> OK
User receives correct response
```

---

## What Does max-attempts Mean

Configuration:

```yaml
max-attempts: 3
```

This does **not mean 3 retries**.

It means:

```text
3 total tries
= 1 initial try
+ 2 retries
```

Real Sequence:

```text
Try 1: initial call
Try 2: retry #1
Try 3: retry #2
```

And that's why in the logs we see:

```text
Retry attempt #1
Retry attempt #2
Retry exhausted all 3 attempts
```

---

## What Is Exponential Backoff

Configuration:

```yaml
wait-duration: 500ms
enable-exponential-backoff: true
exponential-backoff-multiplier: 2
```

`enable-exponential-backoff: true` means that Resilience4j **does not wait the same amount of time** between retries, so **wait_time = delay_base × 2^(attempt - 1)**.

Instead of this:

```text
failure
wait 500ms
failure
wait 500ms
failure
```

does this:

```text
failure
wait 500ms
failure
wait 1000ms
failure
```

The wait time is multiplied by `2` each time:

```text
500ms * 2 = 1000ms
1000ms * 2 = 2000ms
...
```

In this demo, `max-attempts=3`, so there are only two waits:

```text
500ms + 1000ms = unos 1500ms de backoff
```

---

## Why Does Backoff Exist

The backoff avoids overloading a service that is already failing.

Without backoff:

```text
cliente A immediate retry
cliente B immediate retry
cliente C immediate retry
product-service receives a storm of retries (retry storm)
```

With backoff:

```text
cliente A waits
cliente B waits
cliente C waits
product-service has some time to recover
```

In real systems, **jitter** is often added as well, which is a small random delay to ensure that all clients do not retry at the exact same millisecond, so **wait_time = delay_base × 2^n + random(0, 1000ms)**.

---

## Retry Test

Script:

```bash
./code/scripts/test-retry.sh
```

What does it do:

1. Turns `product-service` to `normal`.
2. Makes healthy calls to warm up the cache and close the circuit.
3. Sets `product-service` to `error`.
4. Launches a single user calling:

```http
GET /orders/products
```

Internally occurs:

```text
order-service -> product-service /products  -> HTTP 500 
wait 500ms
order-service -> product-service /products  -> HTTP 500
wait 1000ms
order-service -> product-service /products  -> HTTP 500
Retry exhausted
Fallback returns cache
```

Expected logs:

```text
Retry [productService] attempt #1 after error: Product service returned HTTP 500
Retry [productService] attempt #2 after error: Product service returned HTTP 500
Retry [productService] exhausted all 3 attempts. Last error: Product service returned HTTP 500
```

The HTTP final can be `200 OK` because the fallback returns cached data.

To see more details, check the [Retry Documentation](RETRY_Doc.md).  

---

# 2. **CircuitBreaker**

## What Problem Does It Solve

Retry is useful for transient failures. But if the service is really broken, keep calling only makes the system worse.

CircuitBreaker avoids that.

```text
Service fails too often
        |
        v
CircuitBreaker opens
        |
        v
order-service leaves calls to product-service during a while
        |
        v
product-service has time to recover
```

---

## States

```text
CLOSED
  |
  | too many failures
  v
OPEN
  |
  | wait-duration passes + new call arrives
  v
HALF_OPEN
  |
  | test calls OK
  v
CLOSED
```

| State | Behavior |
|--------|----------------|
| `CLOSED` | Everything works normally. Counts successes and failures. |
| `OPEN` | Rejects calls immediately. Does not call product-service. |
| `HALF_OPEN` | Allows a few test calls to pass through. |

---

## Configuration

```yaml
sliding-window-size: 5
failure-rate-threshold: 50
wait-duration-in-open-state: 500ms
permitted-number-of-calls-in-half-open-state: 3
automatic-transition-from-open-to-half-open-enabled: false
```

This means:

```text
window = last 5 calls
if >= 50% fail -> OPEN
wait 500ms in OPEN
next call after waiting -> HALF_OPEN
3 healthy calls in HALF_OPEN -> CLOSED
```

---

## CircuitBreaker Test

Script:

```bash
./code/scripts/test-circuit-breaker.sh
```

Flow:

```text
1 healthy call
4 calls with product-service in error
```

The window remains:

```text
1 success + 4 failures = 5 calls
failure rate = 80%
```

As `80% > 50%`, the circuit opens:

```text
CircuitBreaker [productService]: CLOSED -> OPEN
```

Then:

```text
OPEN -> reject calls immediately
wait 1s
product-service comes back to normal
next call -> OPEN -> HALF_OPEN
3 healthy calls -> HALF_OPEN -> CLOSED
```

Expected logs:

```text
CircuitBreaker [productService]: CLOSED -> OPEN
CircuitBreaker [productService] OPEN - call rejected immediately (fail-fast)
CircuitBreaker [productService]: OPEN -> HALF_OPEN
CircuitBreaker [productService]: HALF_OPEN -> CLOSED
```

To see more details, check the [CircuitBreaker Documentation](CIRCUITBREAKER_Doc.md).

---

# 3. **Fallback**

## What Problem Does It Solve

Fallback responds to this question:

```text
If everything fails, what do I return?
```

Without fallback:

```text
product-service fails
order-service fails
usuario receives error
```

With fallback:

```text
product-service fails
order-service returns a safe response
usuario receives controlled degradation
```

---

## Where Is Fallback Used In This Project

### getAllProducts()

Used by:

```http
GET /orders/products
```

Fallback:

```java
public List<ProductDTO> circuitFallbackAll(Throwable t) {
    return lastKnownProducts.isEmpty()
        ? List.of(ProductDTO.unavailable("unknown"))
        : lastKnownProducts;
}
```

What it does:

```text
If there is cache -> return last known good products
If there is no cache -> return unavailable product
```

Seen in Retry and CircuitBreaker:

```text
CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list.
```

### getProduct(id)

Used by:

```http
POST /orders
```

Fallbacks:

```text
timeoutFallbackProduct   -> unavailable product
bulkheadFallbackProduct  -> unavailable product
circuitFallbackProduct   -> unavailable product
```

The order does not fail, keeps going with degraded product info:

```text
status = PENDING_PRODUCT_INFO
```

---

## Fallback is not an isolated pattern

Fallback appears as a consequence of other patterns:

```text
Retry spends all attempts -> fallback
CircuitBreaker is OPEN    -> fallback
Bulkhead is full          -> fallback
TimeLimiter expires       -> fallback
```

The idea is always the same:

```text
I can not obtain the real response
        |
        v
I return a safe alternative
```

To see more details, check the [Fallback Documentation](FALLBACK_Doc.md).

---

# 4. **Bulkhead**

## What Problem Does It Solve

Bulkhead limits the number of concurrent calls that can enter a dependency.

In microservices:

```text
If product-service is slow,
I don't let it consume all the concurrency of order-service.
```

---

## Configuration

```yaml
bulkhead:
  instances:
    productService:
      max-concurrent-calls: 5
      max-wait-duration: 100ms
```

It means:

```text
maximum 5 simultaneous calls to product-service
if a sixth call arrives, it waits up to 100ms
if no slot is available, it is rejected by Bulkhead
```

---

## Bulkhead Test

Script:

```bash
./code/scripts/test-bulkhead.sh
```

Uses:

```http
POST /orders
```

Test Configuration:

```bash
BULKHEAD_LIMIT=5
TOTAL_REQUESTS=10
```

Flow:

```text
10 concurrent orders
        |
        v
Bulkhead allows 5
        |
        |-- 5 enter
        |-- 5 wait 100ms and then are rejected
        |
product-service takes 5s to respond
        |
        v
Bulkhead cuts the 5 waiting calls
```

Expected logs:

```text
BULKHEAD FULL: Too many concurrent calls to product-service (max 5)
```

To see more details, check the [Bulkhead Documentation](BULKHEAD_Doc.md).

---

# 5. **TimeLimiter / Timeout**

## What Problem Does It Solve

Timeout avoids waiting indefinitely for a slow dependency.

In this test:

```yaml
timeout-duration: 3s
```

But `product-service` in `slow` mode takes:

```text
5s
```

Because of that:

```text
The call enters
product-service takes 5s
TimeLimiter cuts at 3s
fallback returns ProductDTO.unavailable(id)
```

---

## Why Does The Bulkhead Test Also Show Timeout

To see Bulkhead, you need to keep the first calls occupied.

That's why the test sets:

```text
product-service = slow
```

Then, it happens:

```text
5 calls enter to bulkhead
  -> as product-service takes 5s
  -> TimeLimiter cuts at 3s

5 calls do not enter bulkhead
  -> wait 100ms
  -> Bulkhead fallback
```

Expected results:

```text
5 ADMITTED_TIMEOUT
5 BULKHEAD_FAST
```

Expected logs:

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline
BULKHEAD FULL: Too many concurrent calls to product-service (max 5)
```

---

## Isolated Test Of TimeLimiter

Script:

```bash
./code/scripts/test-timeout.sh
```

Flow:

```text
1 order
product-service = slow
product-service takes 5s
TimeLimiter cuts at 3s
fallback returns ProductDTO.unavailable(id)
OrderService creates order PENDING_PRODUCT_INFO
```

Expected logs:

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline
Order created: ..., status=PENDING_PRODUCT_INFO
```

To see more details, check the [TimeLimiter Documentation](TIMEOUT_Doc.md).

---

## How To Read The Logs

| Log | Meaning |
|-----|---------|
| `Retry attempt #1` | initial failure, starts first retry |
| `Retry attempt #2` | second retry |
| `Retry exhausted all 3 attempts` | initial attempt + 2 retries failed |
| `CircuitBreaker: CLOSED -> OPEN` | threshold of failures reached |
| `OPEN - call rejected immediately` | it does not call product-service |
| `OPEN -> HALF_OPEN` | recovery test |
| `HALF_OPEN -> CLOSED` | recovery confirmed |
| `BULKHEAD FULL` | no concurrent slots available |
| `TIMEOUT` | the admitted call took more than 3s |
| `Returning cached product list` | cached fallback |


Each test demonstrates something different:

| Script | Endpoint | Principal Pattern | Also seen |
|--------|----------|------------------|---------------|
| `test-retry.sh` | `GET /orders/products` | Retry | Fallback, CircuitBreaker registra error |
| `test-circuit-breaker.sh` | `GET /orders/products` | CircuitBreaker | Cached Fallback |
| `test-timeout.sh` | `POST /orders` | TimeLimiter | Fallback |
| `test-bulkhead.sh` | `POST /orders` | Bulkhead | TimeLimiter, Fallback |

---

## Useful Commands

Start:

```bash
docker compose -f code/docker-compose.yml up --build
```

Logs of `order-service`:

```bash
docker compose -f code/docker-compose.yml logs -f order-service
```

Logs of `product-service`:

```bash
docker compose -f code/docker-compose.yml logs -f product-service
```

Search Retry:

```bash
docker compose -f code/docker-compose.yml logs order-service | grep 'Retry \[productService\]'
```

Search CircuitBreaker:

```bash
docker compose -f code/docker-compose.yml logs order-service | grep 'CircuitBreaker \[productService\]'
```

Search Bulkhead:

```bash
docker compose -f code/docker-compose.yml logs order-service | grep 'BULKHEAD FULL'
```

Search Timeout:

```bash
docker compose -f code/docker-compose.yml logs order-service | grep 'TIMEOUT'
```

---

## Takeaways

1. **Retry** tries to recover from temporary failures.
2. **Backoff** makes each retry wait longer than the previous one.
3. **CircuitBreaker** stops calling a dependency that is failing too much.
4. **Fallback** converts a failure into a safe response.
5. **Bulkhead** limits concurrency so that a slow dependency doesn't consume all resources.
6. **TimeLimiter** cuts off slow calls before they block too much time.
7. The patterns are combined; that's why a test can show more than one pattern.
