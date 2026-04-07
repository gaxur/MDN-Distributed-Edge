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
 * Product Service.
 * 
 * Contains in-memory product data and a failure simulation mechanism
 * to test resiliency patterns from the order-service side.
 *
 * Modes:
 *   "normal" → respond immediately
 *   "slow"   → respond after 5 seconds (triggers Timeout/CircuitBreaker)
 *   "error"  → throw HTTP 500 (triggers Retry/CircuitBreaker)
 */
@Service
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);

    // ── Failure simulation state ───────────────────────────────────────────
    private volatile String mode = "normal";

    public void setMode(String mode) {
        if (!List.of("normal", "slow", "error").contains(mode)) {
            throw new IllegalArgumentException("Unknown mode: " + mode + ". Use: normal, slow, error");
        }
        this.mode = mode;
    }

    public String getMode() {
        return mode;
    }

    public void simulateLatencyOrError() throws InterruptedException {
        switch (mode) {
            case "slow" -> {
                log.warn("Simulating SLOW response (5s delay)...");
                Thread.sleep(5000);
            }
            case "error" -> {
                log.error("Simulating ERROR response (500)...");
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Simulated product service failure");
            }
            default -> {
                // normal: do nothing
            }
        }
    }

    // ── In-memory product catalogue ────────────────────────────────────────
    private static final Map<String, Product> PRODUCTS = Map.of(
        "p1", new Product("p1", "Laptop Pro 16",
            "High-performance laptop for developers",
            new BigDecimal("1499.99"), 50),
        "p2", new Product("p2", "Wireless Mouse",
            "Ergonomic wireless mouse with 3-year battery",
            new BigDecimal("29.99"), 200),
        "p3", new Product("p3", "Mechanical Keyboard",
            "Tactile mechanical keyboard, 65% layout",
            new BigDecimal("89.99"), 150),
        "p4", new Product("p4", "4K Monitor",
            "27-inch 4K IPS panel, 144Hz",
            new BigDecimal("649.99"), 30),
        "p5", new Product("p5", "USB-C Hub",
            "7-in-1 USB-C hub with HDMI and PD charging",
            new BigDecimal("49.99"), 300)
    );

    public List<Product> findAll() {
        return List.copyOf(PRODUCTS.values());
    }

    public Optional<Product> findById(String id) {
        return Optional.ofNullable(PRODUCTS.get(id));
    }
}
