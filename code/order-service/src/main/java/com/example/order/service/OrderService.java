package com.example.order.service;

import com.example.order.model.Order;
import com.example.order.model.ProductDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OrderService — Core business logic for order management.
 *
 * Receives ProductServiceFacade in constructor, which already has
 * all resilience patterns applied. This service just needs to:
 * - Call productFacade.getProduct(id)
 * - Trust that it will handle failures gracefully via fallbacks
 * - Handle any remaining exceptions at the controller level
 */

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    // Dependencies
    
    /**
     * Facade that wraps ALL calls to product-service with resilience patterns.
     * 
     * When we call productFacade.getProduct(id), it goes through:
     * CircuitBreaker → Bulkhead → TimeLimiter → Retry → HTTP
     */

    private final ProductServiceFacade productFacade;
    

    /**
     * In-memory store for created orders.
     * 
     * ConcurrentHashMap: Thread-safe without explicit synchronization.
     * Key: Order ID (UUID)
     * Value: Order object with all details
     * 
     * In production: Would be replaced with:
     * - Spring Data JPA repository (for SQL database)
     * - MongoDB or Postgres repository
     * - etc.
     */

    private final Map<String, Order> orders = new ConcurrentHashMap<>();

    
    /**
     * Spring constructor injection.
     * ProductServiceFacade is autowired and injected here.
     * 
     * @param productFacade The resilient facade for product-service calls
     */

    public OrderService(ProductServiceFacade productFacade) {
        this.productFacade = productFacade;
    }


    /**
     * Create a new order for a given product.
     * 
     * Even if product-service is DOWN, SLOW, or OVERLOADED:
     * - Order is still created (status = "PENDING_PRODUCT_INFO")
     * - No exception is thrown
     * - User gets a successful response
     * - Business can review pending orders later
     *
     * This is GRACEFUL DEGRADATION: partial functionality > total failure
     *
     * @param productId ID of the product to order (e.g., "p1", "p2")
     * @param quantity How many units to order (must be > 0)
     * @return Order object with generated ID, timestamp, and status
     * @throws Exception if something goes wrong (rare with resilience patterns)
     */

    public Order createOrder(String productId, int quantity) throws Exception {
        
        log.info("Creating order: product={}, quantity={}", productId, quantity);

        // Call product-service with full resilience protection
        // This is the KEY operation that demonstrates Resilience4j patterns.
        // CompletableFuture<ProductDTO> is async, so we call .get() to wait
        ProductDTO product = productFacade.getProduct(productId).get();

        // Create order object
        Order order = Order.of(productId, quantity, product);
        
        // Store order in memory
        // In production: Would save to database here with:
        // return orderRepository.save(order);
        orders.put(order.orderId(), order);

        log.info("Order created: id={}, status={}", order.orderId(), order.status());
        return order;
    }


    /**
     * Retrieve all orders created so far.
     * 
     * @return List of all Order objects from in-memory store
     *         (In production: would query database with pagination)
     */

    public List<Order> getAllOrders() {
        // Return a snapshot of all orders
        // new ArrayList() creates a defensive copy to prevent external modification
        return new ArrayList<>(orders.values());
    }


    /**
     * Retrieve the list of available products from product-service.
     *
     * @return List of ProductDTO objects from product-service (or cached if down)
     */
    
    public List<ProductDTO> getAvailableProducts() {
        return productFacade.getAllProducts();
    }


}
