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
 * REST controller for Order Service.
 *
 * Endpoints:
 *   GET  /orders              → list all orders
 *   POST /orders              → create order (triggers resiliency stack)
 *   GET  /orders/products     → list products (via resilient call)
 */
@RestController
@RequestMapping("/orders")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);
    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public List<Order> getAllOrders() {
        return orderService.getAllOrders();
    }

    @PostMapping
    public ResponseEntity<?> createOrder(@RequestBody Map<String, Object> body) {
        String productId = (String) body.get("productId");
        int quantity = (int) body.getOrDefault("quantity", 1);

        if (productId == null || productId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "productId is required"));
        }

        try {
            Order order = orderService.createOrder(productId, quantity);
            return ResponseEntity.ok(order);
        } catch (Exception e) {
            log.error("Failed to create order: {}", e.getMessage());
            return ResponseEntity.internalServerError()
                .body(Map.of("error", "Order creation failed: " + e.getMessage()));
        }
    }

    @GetMapping("/products")
    public List<ProductDTO> getProducts() {
        return orderService.getAvailableProducts();
    }
}
