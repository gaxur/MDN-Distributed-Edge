package com.example.product.controller;

import com.example.product.model.Product;
import com.example.product.service.ProductService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * ProductController — REST API for Product Management.
 *
 * The admin endpoints allow us to simulate different failure scenarios
 * without actually breaking the service (it's all controlled internally).
 * This is ESSENTIAL for testing the order-service's resilience patterns.
 *
 * In a REAL production system, these admin endpoints would:
 * - Be protected with authentication/authorization (OAuth2, JWT, etc.)
 * - Require API keys or admin roles
 * - Have audit logging
 * - Possibly not exist at all (use feature flags via config server instead)
 */

@RestController
public class ProductController {

    private static final Logger log = LoggerFactory.getLogger(ProductController.class);
    private final ProductService productService;


    /**
     * Spring constructor injection.
     * ProductService is autowired and injected here.
     * 
     * @param productService Service layer that provides product data
     */

    public ProductController(ProductService productService) {
        this.productService = productService;
    }


    /**
     * Retrieve all products from the catalog.
     *
     * @return List of all Product objects (as JSON)
     * @throws InterruptedException if sleep is interrupted (slow mode)
     * @throws ResponseStatusException with HTTP 500 (error mode)
     */

    @GetMapping("/products")
    public List<Product> getAllProducts() throws InterruptedException {
        // Simulate latency or error
        // Based on current mode (normal, slow, error)
        productService.simulateLatencyOrError();
        
        log.info("Returning all products");
        return productService.findAll();
    }


    /**
     * Retrieve a single product by its ID.
     *
     * @param id Product ID to fetch (extracted from URL path)
     * @return ResponseEntity containing:
     *         - HTTP 200 with Product if found (as JSON)
     *         - HTTP 404 if not found
     * @throws InterruptedException if sleep is interrupted (slow mode)
     * @throws ResponseStatusException with HTTP 500 (error mode)
     */

    @GetMapping("/products/{id}")
    public ResponseEntity<Product> getProduct(@PathVariable String id) throws InterruptedException {
        // Simulate latency or error
        productService.simulateLatencyOrError();
        
        // Try to find product by ID
        // productService.findById() returns Optional<Product>
        // Optional.map() transforms found product to ResponseEntity with 200 OK
        // Optional.orElse() provides default if not found (ResponseEntity 404)
        return productService.findById(id)
            .map(ResponseEntity::ok)  // If found: HTTP 200 with product
            .orElse(ResponseEntity.notFound().build());  // If not found: HTTP 404
    }


    /**
     * Set the service's failure simulation mode.
     *
     * @param mode The failure simulation mode to activate
     * @return String confirmation message
     * @throws IllegalArgumentException if mode is invalid
     */

    @PostMapping("/admin/mode/{mode}")
    public String setMode(@PathVariable String mode) {
        // Call service to set the mode
        // productService.setMode() validates the mode and throws exception if invalid
        productService.setMode(mode);
        
        // Log the mode change
        // Use warn level so it's visible in logs (admin action, noteworthy)
        log.warn("⚠️  Product service operational mode changed to: {}", mode);
        
        return "Mode set to: " + mode;
    }


    /**
     * Get the current failure simulation mode.
     *
     * @return String with current mode
     */

    @GetMapping("/admin/mode")
    public String getMode() {
        return "Current mode: " + productService.getMode();
    }
}
