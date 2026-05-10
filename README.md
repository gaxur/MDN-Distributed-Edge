# Distributed Edge Programming - Resiliency

> **Stack:** Java 21, Spring Boot 3.2, Resilience4j 2.1, Docker Compose  
> **Goal:** demonstrate client-server resilience patterns between microservices.

This project includes two services:

```text
order-service   -> client service that calls product-service
product-service -> remote dependency that can fail, be slow or respond normally
```

`order-service` protects its calls to `product-service` using:

| Pattern | For what it's used | Test |
|--------|----------------|------|
| Retry | retry transient failures | `code/scripts/test-retry.sh` |
| CircuitBreaker | stop calling a broken service | `code/scripts/test-circuit-breaker.sh` |
| Fallback | return a safe response | appears in all |
| Bulkhead | limit concurrency to a dependency | `code/scripts/test-bulkhead.sh` |
| TimeLimiter | cut off slow calls | `code/scripts/test-timeout.sh` |

---

## Structure

```text
.
├── README.md
├── slides/
│   └── M7-Resiliency.md
│   ...
│   
└── code/
    ├── docker-compose.yml
    ├── product-service/
    │   └── src/main/java/com/example/product/
    │       ├── controller/ProductController.java
    │       └── service/ProductService.java
    │       ...
    │ 
    ├── order-service/
    │   └── src/main/
    │       ├── java/com/example/order/
    │       │   ├── service/ProductServiceFacade.java
    │       │   └── config/ResilienceEventLogger.java
    │       └── resources/application.yml
    │       ...
    │ 
    └── scripts/
        ├── test-retry.sh
        ├── test-circuit-breaker.sh
        ├── test-timeout.sh
        └── test-bulkhead.sh
```

---

## Fast Start

From the root of the repository:

```bash
docker compose -f code/docker-compose.yml up --build
```

In another terminal, view logs of the `order-service`:

```bash
docker compose -f code/docker-compose.yml logs -f order-service
```

And if you want to see the behavior of the remote service:

```bash
docker compose -f code/docker-compose.yml logs -f product-service
```

---

## Main Endpoints

### order-service

| Method | URL | Usage |
|--------|-----|-------|
| GET | `http://localhost:8080/orders/products` | list products using `getAllProducts()` |
| POST | `http://localhost:8080/orders` | create order using `getProduct(id)` |
| GET | `http://localhost:8080/orders` | list created orders |
| GET | `http://localhost:8080/actuator/health` | health status and circuit breaker |


### product-service

| Method | URL | Usage |
|--------|-----|-------|
| GET | `http://localhost:8081/products` | list products |
| GET | `http://localhost:8081/products/{id}` | get product by id |
| POST | `http://localhost:8081/admin/mode/normal` | set normal mode |
| POST | `http://localhost:8081/admin/mode/slow` | set slow mode (5s delay) |
| POST | `http://localhost:8081/admin/mode/error` | set error mode (returns HTTP 500) |
| GET | `http://localhost:8081/admin/mode` | get current mode |

---

## Resilience4j Configuration

Main Configuration File:

```text
code/order-service/src/main/resources/application.yml
```

Important Values:

```yaml
resilience4j:
  timelimiter:
    instances:
      productService:
        timeout-duration: 3s

  retry:
    retry-aspect-order: 2
    instances:
      productService:
        max-attempts: 3
        wait-duration: 500ms
        enable-exponential-backoff: true
        exponential-backoff-multiplier: 2

  circuitbreaker:
    circuit-breaker-aspect-order: 1
    instances:
      productService:
        sliding-window-size: 5
        failure-rate-threshold: 50
        wait-duration-in-open-state: 500ms
        permitted-number-of-calls-in-half-open-state: 3

  bulkhead:
    instances:
      productService:
        max-concurrent-calls: 5
        max-wait-duration: 100ms
```

The explicit order:

```text
CircuitBreaker -> Retry -> HTTP call
```

allowing to see the retries before the CircuitBreaker registers the final failure.

---

## Pattern Tests

Before running the scripts, make sure the containers are up:

```bash
docker compose -f code/docker-compose.yml up --build
```

### **Retry**

```bash
./code/scripts/test-retry.sh
```

Demonstrates:

- 1 user call
- 3 total attempts to product-service
- 2 retries visible
- backoff: 500ms + 1000ms
- fallback cached at the end

Main logs:

```text
Retry [productService] attempt #1
Retry [productService] attempt #2
Retry [productService] exhausted all 3 attempts
```

### **CircuitBreaker**

```bash
./code/scripts/test-circuit-breaker.sh
```

Demonstrates:

```text
CLOSED -> OPEN -> HALF_OPEN -> CLOSED
```

Main logs:

```text
CircuitBreaker [productService]: CLOSED -> OPEN
CircuitBreaker [productService] OPEN - call rejected immediately
CircuitBreaker [productService]: OPEN -> HALF_OPEN
CircuitBreaker [productService]: HALF_OPEN -> CLOSED
```

### **Bulkhead** + **TimeLimiter**

```bash
./code/scripts/test-bulkhead.sh
```

Demonstrates:

- 10 concurrent requests
- 5 are admitted by bulkhead
- 5 are rejected quickly by bulkhead
- the 5 admitted finish in timeout because product-service takes 5s

Main logs:

```text
BULKHEAD FULL: Too many concurrent calls to product-service (max 5)
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline
```

### **TimeLimiter**

```bash
./code/scripts/test-timeout.sh
```

Demonstrates:

- product-service lasts 5s
- order-service cuts the call at 3s
- its created an order with status PENDING_PRODUCT_INFO


Main logs:

```text
TIMEOUT: product-service call for id=p1 exceeded 3-second deadline
Order created: ..., status=PENDING_PRODUCT_INFO
```


### **Fallback**

The fallback is used in all the above patterns, either as a final safety net after retries and circuit breaker, or as a quick response when bulkhead is full or time limit is exceeded.

Examples of fallback usage:

| Method | Fallback |
|--------|----------|
| `getAllProducts()` | returns cached products |
| `getProduct(id)` per timeout | returns `ProductDTO.unavailable(id)` |
| `getProduct(id)` per full bulkhead | returns `ProductDTO.unavailable(id)` |
| `createOrder()` with unavailable product | creates order `PENDING_PRODUCT_INFO` |

That is why sometimes the user receives HTTP 200 even though there are failures internally: the app is degrading safely (Graceful Degradation).

---

## Module Documentation

```text
slides/M7-Resiliency.md
```

---

## Troubleshooting

### Is Docker running?

Rebuild and restart the containers:

```bash
docker compose -f code/docker-compose.yml down -v
docker compose -f code/docker-compose.yml up --build
```

### Retry doesn't appear

Check:

- `product-service` is in `error` mode.
- `order-service` was rebuilt.
- the CircuitBreaker was not already `OPEN`.
- these properties exist:

```yaml
circuit-breaker-aspect-order: 1
retry-aspect-order: 2
```

### Bulkhead doesn't appear

Check:

- `max-concurrent-calls: 5`.
- `test-bulkhead.sh` sends `10` requests.
- `POST /orders` is used, not `GET /orders/products`.

### CircuitBreaker doesn't close

Check:

- `product-service` turns back to `normal`.
- you wait more than `500ms`.
- you make 3 healthy calls in `HALF_OPEN`.

---

## Future Improvements

- Use of Redis for shared state (circuit breaker, fallback cache) in a real distributed environment, instead of local cache (may store stale data) :

```yaml
circuitbreaker:
  instances:
    productService:
      sliding-window-size: 5
      failure-rate-threshold: 50
      wait-duration-in-open-state: 500ms
      permitted-number-of-calls-in-half-open-state: 3
      record-exceptions:
        - java.io.IOException
      ignore-exceptions:
        - com.example.order.exceptions.ProductUnavailableException
      event-consumer-buffer-size: 10 # buffer for resilience events before processing
      shared-state:
        enabled: true
        redis:
          host: redis 
          port: 6379 # Redis connection for shared state across multiple order-service instances
```

- Use of Jitter (random variation) in backoff to avoid thundering herd problem, so **wait_time = delay_base × 2^n + random(0, 1000ms)** :

```yaml
enable-jitter: true
jitter-range: 1000ms # adds up to 1s random delay to each retry
```

---

## References

- Resilience4j Documentation: https://resilience4j.readme.io/docs
- Spring Boot Resilience4j Starter: https://docs.spring.io/spring-boot/docs/current/reference/htmlsingle/#actuator-resilience4j
- Nibcocchi/learn-microservices: https://github.com/nbicocchi/learn-microservices/tree/main/modules/resiliency/slides
