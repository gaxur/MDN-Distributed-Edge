package com.example.product.service;

import com.example.product.model.Product;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * ProductService — Business logic for product management.
 *
 * This service can simulate different failure modes on demand,
 * allowing us to test the order-service's resilience patterns.
 *
 * In production, a real product service wouldn't have these admin endpoints.
 *
 * Simulated failure modes:
 * ───────────────────────
 * 1. "normal"  → Respond immediately (default)
 * 2. "slow"    → Add 5-second delay to all responses
 *               (Tests Timeout and Circuit Breaker patterns)
 * 3. "error"   → Throw HTTP 500 Internal Server Error
 *               (Tests Retry and Circuit Breaker patterns)
 */

@Service
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);

    /**
     * Current operational mode of this service.
     * 
     * Volatile: Ensures thread-safe visibility of writes across threads.
     * When admin endpoint changes mode, all subsequent calls see the new value
     * without needing synchronization.
     *
     * Valid values: "normal", "slow", "error"
     */

    private volatile String mode = "normal";


    /**
     * Set the operational mode for failure simulation.
     *
     * @param mode "normal" (responsive), "slow" (5s delay), or "error" (HTTP 500)
     * @throws IllegalArgumentException if mode is not one of the valid values
     */

    public void setMode(String mode) {
        // Validate mode is one of the allowed values
        if (!List.of("normal", "slow", "error").contains(mode)) {
            throw new IllegalArgumentException(
                "Unknown mode: " + mode + ". Use: normal, slow, error"
            );
        }
        this.mode = mode;
    }


    /**
     * Get the current operational mode.
     *
     * @return Current mode string ("normal", "slow", or "error")
     */

    public String getMode() {
        return mode;
    }


    /**
     * Simulate latency or error based on current mode.
     *
     * This method is called by the controller for EVERY product request
     * (both /products and /products/{id}).
     *
     * @throws InterruptedException if thread is interrupted during sleep
     * @throws ResponseStatusException with HTTP 500 if mode is "error"
     */
    public void simulateLatencyOrError() throws InterruptedException {
        switch (mode) {
            case "slow" -> {
                // SLOW mode: Add 5-second delay
                // Purpose: Test Timeout pattern (TimeLimiter timeout is 3 seconds)
                //          Test Circuit Breaker (will see consecutive timeouts)
                //          Test Retry (some retries might succeed if load decreases)
                log.warn("⏳ SLOW MODE: Adding 5-second delay to simulate slow response");
                Thread.sleep(5000);  // Sleep for 5 seconds
            }
            case "error" -> {
                // ERROR mode: Return HTTP 500
                // Purpose: Test Retry pattern (will retry 3 times)
                //          Test Circuit Breaker (will count failures)
                //          Test fallback methods in order-service
                log.error("💥 ERROR MODE: Throwing HTTP 500 Internal Server Error");
                throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Simulated product service failure"
                );
            }
            default -> {
                // NORMAL mode: Do nothing
                // Just return immediately, respond to requests normally
                log.debug("✅ NORMAL MODE: Responding normally");
            }
        }
    }


    /**
     * In-memory product catalog with 5 sample products.
     *
     * In production: Would be loaded from:
     * - SQL database (via Spring Data JPA)
     * - NoSQL database (MongoDB, etc.)
     * - Cache (Redis)
     * - External API
     * - etc.
     */

    private static final Map<String, Product> PRODUCTS = Map.of(
        "p1", new Product(
            "p1",
            "Laptop Pro 16",
            "High-performance laptop for developers",
            new BigDecimal("1499.99"),
            50  // 50 units in stock
        ),
        "p2", new Product(
            "p2",
            "Wireless Mouse",
            "Ergonomic wireless mouse with 3-year battery",
            new BigDecimal("29.99"),
            200  // Plenty of stock
        ),
        "p3", new Product(
            "p3",
            "Mechanical Keyboard",
            "Tactile mechanical keyboard, 65% layout",
            new BigDecimal("89.99"),
            150  // Good stock levels
        ),
        "p4", new Product(
            "p4",
            "4K Monitor",
            "27-inch 4K IPS panel, 144Hz",
            new BigDecimal("649.99"),
            30  // Limited stock
        ),
        "p5", new Product(
            "p5",
            "USB-C Hub",
            "7-in-1 USB-C hub with HDMI and PD charging",
            new BigDecimal("49.99"),
            300  // High demand, lots of stock
        )
    );


    /**
     * Retrieve all products from the catalog.
     *
     * Note: This method does NOT call simulateLatencyOrError().
     * The controller is responsible for calling that method.
     *
     * @return Immutable copy of all products in the catalog
     */

    public List<Product> findAll() {
        // Return immutable copy to prevent external modification
        // (Though we copy the list, each Product is a record and immutable anyway)
        return List.copyOf(PRODUCTS.values());
    }


    /**
     * Retrieve a single product by ID.
     *
     * @param id Product ID to look up (e.g., "p1", "p2", etc.)
     * @return Optional containing Product if found, empty if not found
     */
    
    public Optional<Product> findById(String id) {
        // Map.get() returns null if key not found
        // Optional.ofNullable() wraps it: empty Optional if null, otherwise wrapped value
        return Optional.ofNullable(PRODUCTS.get(id));
    }
}
