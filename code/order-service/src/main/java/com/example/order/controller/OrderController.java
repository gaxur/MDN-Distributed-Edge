package com.example.order.controller;

import com.example.order.model.Order;
import com.example.order.model.ProductDTO;
import com.example.order.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * OrderController — REST API for Order Management.
 *
 * Exposes HTTP endpoints for:
 * - Creating orders (with full resilience protection)
 * - Listing orders
 * - Fetching available products
 *
 * All business logic delegates to OrderService.
 * All resilience logic is in ProductServiceFacade.
 * This layer only handles:
 * - HTTP request parsing
 * - HTTP response formatting
 * - Basic validation
 * - Error handling
 */

@RestController
@RequestMapping("/orders")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);
    private final OrderService orderService;

    /**
     * Spring constructor injection.
     * OrderService is autowired and injected here.
     * 
     * @param orderService Service layer that handles order logic
     */
    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }


    /**
     * Retrieve all orders created so far.
     *
     * @return List of all Order objects from the in-memory store
     */

    @GetMapping
    public List<Order> getAllOrders() {
        // Delegate to service layer
        return orderService.getAllOrders();
    }


    /**
     * Create a new order for a given product.
     *
     * Even when product-service is down, we return HTTP 200
     * instead of HTTP 500. This is graceful degradation: the order
     * is created with pending status, allowing business to process it manually later.
     *
     * @param body JSON request body containing productId and quantity
     *             Example: { "productId": "p1", "quantity": 2 }
     * @return ResponseEntity with:
     *         - 200 OK and created Order if successful
     *         - 400 Bad Request if input invalid (missing productId)
     *         - 500 Internal Server Error if unexpected failure
     */

    @PostMapping
    public ResponseEntity<?> createOrder(@RequestBody Map<String, Object> body) {
        // Extract and validate request parameters
        String productId = (String) body.get("productId");
        int quantity = (int) body.getOrDefault("quantity", 1);

        // Validate productId
        if (productId == null || productId.isBlank()) {
            // Missing or empty productId: reject with 400 Bad Request
            return ResponseEntity.badRequest().body(
                Map.of("error", "productId is required")
            );
        }

        try {
            // Delegate to service (which calls facade with resilience)
            //
            // If product-service is available: Create confirmed order
            // If product-service is down: Create pending order (fallback)
            Order order = orderService.createOrder(productId, quantity);
            
            // Return 200 OK with created order
            return ResponseEntity.ok(order);

        } catch (Exception e) {
            // Handle unexpected exceptions
            // This should rarely happen thanks to resilience patterns,
            // but we handle it gracefully just in case
            log.error("Failed to create order: {}", e.getMessage());
            return ResponseEntity.internalServerError()
                .body(Map.of("error", "Order creation failed: " + e.getMessage()));
        }
    }


    /**
     * Retrieve the list of available products from product-service.
     *
     * This endpoint demonstrates the getAllProducts() method which uses
     * a simplified resilience stack and returns CACHED data as fallback 
     * instead of unavailable placeholders.
     *
     * @return List of ProductDTO objects (fresh or cached)
     */

    @GetMapping("/products")
    public List<ProductDTO> getProducts() {
        // Delegate to service, which calls facade's getAllProducts()
        return orderService.getAvailableProducts();
    }

}
