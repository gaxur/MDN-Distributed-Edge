package com.example.order.service;

import com.example.order.client.ProductHttpClient;
import com.example.order.model.ProductDTO;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.ratelimiter.RequestNotPermittedException;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
 *  M7 — Resiliency Patterns Demo
 *  ProductServiceFacade — all patterns applied in correct order
 * ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
 *
 * Decorator execution order (outermost → innermost):
 *   RateLimiter → CircuitBreaker → Bulkhead → TimeLimiter → Retry → call
 *
 * Pattern summary:
 *   @RateLimiter   — max 5 calls/second (prevent overload)
 *   @CircuitBreaker — open after 50% failures in last 10 calls
 *   @Bulkhead      — max 5 concurrent calls (semaphore type)
 *   @TimeLimiter   — 3s timeout per call
 *   @Retry         — up to 3 attempts with exponential backoff
 */
@Service
public class ProductServiceFacade {

    private static final Logger log = LoggerFactory.getLogger(ProductServiceFacade.class);

    private final ProductHttpClient productHttpClient;

    // Simple in-memory cache for fallback (production: use Redis)
    private volatile List<ProductDTO> lastKnownProducts = List.of();

    public ProductServiceFacade(ProductHttpClient productHttpClient) {
        this.productHttpClient = productHttpClient;
    }

    // ── getProduct — all patterns stacked ────────────────────────────────

    /**
     * Fetch a product by ID with full resiliency stack.
     *
     * Note: TimeLimiter requires CompletableFuture return type.
     * The actual call runs in a separate thread via supplyAsync.
     */
    @RateLimiter(name = "productService", fallbackMethod = "rateLimitFallbackProduct")
    @CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackProduct")
    @Bulkhead(name = "productService", fallbackMethod = "bulkheadFallbackProduct")
    @TimeLimiter(name = "productService", fallbackMethod = "timeoutFallbackProduct")
    @Retry(name = "productService")
    public CompletableFuture<ProductDTO> getProduct(String id) {
        log.info("→ Calling product-service for id={}", id);
        return CompletableFuture.supplyAsync(() -> productHttpClient.findById(id));
    }

    // ── getAllProducts — CircuitBreaker + RateLimiter only ────────────────

    @RateLimiter(name = "productService", fallbackMethod = "rateLimitFallbackAll")
    @CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackAll")
    @Retry(name = "productService")
    public List<ProductDTO> getAllProducts() {
        log.info("→ Calling product-service for all products");
        List<ProductDTO> products = productHttpClient.findAll();
        // Update cache on successful call
        lastKnownProducts = products;
        return products;
    }

    // ━━━ Fallback Methods ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // IMPORTANT: Fallback method signatures must match the primary method
    // plus one additional Throwable/Exception parameter.

    // -- Timeout fallbacks (TimeLimiter)
    public CompletableFuture<ProductDTO> timeoutFallbackProduct(String id, Throwable t) {
        log.warn("⏱  TIMEOUT calling product-service for id={}. Returning unavailable.", id);
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    // -- Bulkhead fallbacks
    public CompletableFuture<ProductDTO> bulkheadFallbackProduct(String id, Throwable t) {
        log.warn("🚧 BULKHEAD full for product id={}. Too many concurrent calls.", id);
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    // -- Circuit Breaker fallbacks
    public CompletableFuture<ProductDTO> circuitFallbackProduct(String id, CallNotPermittedException e) {
        log.warn("⚡ CIRCUIT OPEN for product id={}. Failing fast.", id);
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    public CompletableFuture<ProductDTO> circuitFallbackProduct(String id, Throwable t) {
        log.warn("⚡ CIRCUIT fallback (general) for product id={}: {}", id, t.getMessage());
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    public List<ProductDTO> circuitFallbackAll(Throwable t) {
        log.warn("⚡ CIRCUIT fallback for getAllProducts — returning cached data. Reason: {}", t.getMessage());
        return lastKnownProducts.isEmpty()
            ? List.of(ProductDTO.unavailable("unknown"))
            : lastKnownProducts;
    }

    // -- Rate Limiter fallbacks
    public CompletableFuture<ProductDTO> rateLimitFallbackProduct(String id, RequestNotPermittedException e) {
        log.warn("🚦 RATE LIMIT exceeded for product id={}.", id);
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    public CompletableFuture<ProductDTO> rateLimitFallbackProduct(String id, Throwable t) {
        log.warn("🚦 RATE LIMIT fallback for product id={}: {}", id, t.getMessage());
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    public List<ProductDTO> rateLimitFallbackAll(RequestNotPermittedException e) {
        log.warn("🚦 RATE LIMIT exceeded for getAllProducts.");
        return lastKnownProducts;
    }

    public List<ProductDTO> rateLimitFallbackAll(Throwable t) {
        log.warn("🚦 RATE LIMIT fallback for getAllProducts: {}", t.getMessage());
        return lastKnownProducts;
    }
}
