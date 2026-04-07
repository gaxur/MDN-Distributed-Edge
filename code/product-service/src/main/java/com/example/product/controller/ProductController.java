package com.example.product.controller;

import com.example.product.model.Product;
import com.example.product.service.ProductService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller for Product Service.
 * 
 * Exposes special endpoints to SIMULATE failures for demo purposes:
 *   POST /admin/mode/slow    → adds 5s delay to all responses
 *   POST /admin/mode/error   → returns 500 on all product calls
 *   POST /admin/mode/normal  → back to normal
 */
@RestController
public class ProductController {

    private static final Logger log = LoggerFactory.getLogger(ProductController.class);
    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping("/products")
    public List<Product> getAllProducts() throws InterruptedException {
        productService.simulateLatencyOrError();
        log.info("Returning all products");
        return productService.findAll();
    }

    @GetMapping("/products/{id}")
    public ResponseEntity<Product> getProduct(@PathVariable String id) throws InterruptedException {
        productService.simulateLatencyOrError();
        return productService.findById(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    // ── Admin endpoints to control simulation ──────────────────────────────

    @PostMapping("/admin/mode/{mode}")
    public String setMode(@PathVariable String mode) {
        productService.setMode(mode);
        log.warn("⚠️  Product service mode changed to: {}", mode);
        return "Mode set to: " + mode;
    }

    @GetMapping("/admin/mode")
    public String getMode() {
        return "Current mode: " + productService.getMode();
    }
}
