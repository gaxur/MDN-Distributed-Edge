package com.example.order.service;

import com.example.order.client.ProductHttpClient;
import com.example.order.model.ProductDTO;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 *  ProductServiceFacade — all patterns applied in correct order
 *
 * This class is the heart of the resiliency project.
 * It wraps all calls to the product-service with a stack of protective patterns.
 *
 * Decorator execution order (outermost → innermost):
 *   CircuitBreaker → Bulkhead → TimeLimiter → Retry → HTTP Call
 *
 * Pattern summary:
 *   @CircuitBreaker — Open after detecting 50% failures in last 5 calls
 *   @Bulkhead      — Limit max concurrent calls to 5 (semaphore type)
 *   @TimeLimiter   — Enforce 3-second timeout per call (async required)
 *   @Retry         — Try up to 3 total attempts with exponential backoff (500ms, 1000ms)
 *
 * Fallback strategy: Each pattern has its own fallback method
 *   CircuitBreaker → circuitFallbackProduct() / circuitFallbackAll()
 *   Bulkhead       → bulkheadFallbackProduct()
 *   TimeLimiter    → timeoutFallbackProduct()
 *   Any pattern    → Returns unavailable product placeholder for graceful degradation
 */

@Service
public class ProductServiceFacade {

    private static final Logger log = LoggerFactory.getLogger(ProductServiceFacade.class);

    // HTTP Client
    private final ProductHttpClient productHttpClient;

    // Cache for fallback scenarios
    // Volatile: thread-safe read/write without synchronization
    // In production: should use Redis or other distributed cache
    private volatile List<ProductDTO> lastKnownProducts = List.of();

    public ProductServiceFacade(ProductHttpClient productHttpClient) {
        this.productHttpClient = productHttpClient;
    }


    /**
     * Fetch a single product by ID with complete resiliency protection.
     *
     * @param id Product ID to fetch (e.g., "p1", "p2", etc.)
     * @return CompletableFuture<ProductDTO> - async result containing product data
     *         Returns unavailable product on any failure via fallback methods
     */

    @CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackProduct")
    @Bulkhead(name = "productService", fallbackMethod = "bulkheadFallbackProduct")
    @TimeLimiter(name = "productService", fallbackMethod = "timeoutFallbackProduct")
    @Retry(name = "productService")
    public CompletableFuture<ProductDTO> getProduct(String id) {
        log.info("→ Calling product-service for id={}", id);
        
        // Execute the HTTP call in a separate thread pool
        // This is REQUIRED for TimeLimiter to work properly:
        // - If call completes in time (< 3s): return result
        // - If call exceeds 3s: cancel the CompletableFuture and trigger timeout fallback
        return CompletableFuture.supplyAsync(() -> productHttpClient.findById(id));
    }


    /**
     * Fetch all products with simplified resiliency (CircuitBreaker + Retry).
     *
     * @return List of products (either fresh from service or cached on failure)
     */

    @CircuitBreaker(name = "productService", fallbackMethod = "circuitFallbackAll")
    @Retry(name = "productService")
    public List<ProductDTO> getAllProducts() {
        log.info("→ Calling product-service for all products");
        
        // Make HTTP call to product-service
        List<ProductDTO> products = productHttpClient.findAll();
        
        // On successful call: update our cache with fresh data
        // This allows fallback method to return "last known good" data if service fails later
        lastKnownProducts = products;
        
        return products;
    }

    
    /**
     * Called when product-service call exceeds 3-second timeout.
     *
     * @param id Product ID that timed out
     * @param t Throwable - the timeout exception (usually TimeoutException)
     * @return Completed CompletableFuture with unavailable product placeholder
     */

    public CompletableFuture<ProductDTO> timeoutFallbackProduct(String id, Throwable t) {
        log.warn("⏱️  TIMEOUT: product-service call for id={} exceeded 3-second deadline. " +
                 "Returning unavailable product placeholder.", id);
        // Return completed future (non-null) with unavailable product
        // This prevents null pointer exceptions and allows order creation to proceed
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }

    
    /**
     * Called when bulkhead semaphore is exhausted (5+ concurrent calls already running).
     *
     * @param id Product ID that couldn't get a bulkhead slot
     * @param t Throwable - BulkheadFullException
     * @return Completed CompletableFuture with unavailable product placeholder
     */

    public CompletableFuture<ProductDTO> bulkheadFallbackProduct(String id, Throwable t) {
        log.warn("🚧 BULKHEAD FULL: Too many concurrent calls to product-service (max 5). " +
                 "Request for id={} rejected. Returning unavailable product.", id);
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }


    /**
     * Called when circuit breaker is in OPEN state (too many failures detected).
     * 
     * Fast failure prevents wasted resources and timeout threads.
     * Instead of waiting 3 seconds for timeout, we reject in milliseconds.
     *
     * @param id Product ID requested while circuit is open
     * @param e CallNotPermittedException - indicates circuit is open
     * @return Completed CompletableFuture with unavailable product placeholder
     */

    public CompletableFuture<ProductDTO> circuitFallbackProduct(String id, CallNotPermittedException e) {
        log.warn("⚡ CIRCUIT BREAKER OPEN: product-service is failing too much. " +
                 "Circuit will stay open briefly before testing recovery. " +
                 "Request for id={} rejected immediately. Returning unavailable product.", id);
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }


    /**
     * Generic circuit breaker fallback for other error types.
     * 
     * This method handles any exception not specifically caught by the 
     * CallNotPermittedException overload above.
     *
     * @param id Product ID that encountered a circuit breaker error
     * @param t Any Throwable (not specific to circuit breaker state)
     * @return Completed CompletableFuture with unavailable product placeholder
     */

    public CompletableFuture<ProductDTO> circuitFallbackProduct(String id, Throwable t) {
        log.warn("⚡ CIRCUIT BREAKER ERROR for product id={}: {}. Returning unavailable product.", 
                 id, t.getMessage());
        return CompletableFuture.completedFuture(ProductDTO.unavailable(id));
    }


    /**
     * Circuit breaker fallback for getAllProducts() - uses cached data.
     *
     * @param t Throwable - reason circuit breaker opened
     * @return Cached product list, or minimal fallback list
     */
    public List<ProductDTO> circuitFallbackAll(Throwable t) {
        log.warn("⚡ CIRCUIT BREAKER OPEN for getAllProducts(). Returning cached product list. " +
                 "Reason: {}", t.getMessage());
        // Return last known products if available, otherwise minimal fallback
        return lastKnownProducts.isEmpty()
            ? List.of(ProductDTO.unavailable("unknown"))
            : lastKnownProducts;
    }
    
}
