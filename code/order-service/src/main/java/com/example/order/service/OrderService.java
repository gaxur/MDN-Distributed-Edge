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

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final ProductServiceFacade productFacade;
    private final Map<String, Order> orders = new ConcurrentHashMap<>();

    public OrderService(ProductServiceFacade productFacade) {
        this.productFacade = productFacade;
    }

    public Order createOrder(String productId, int quantity) throws Exception {
        log.info("Creating order: product={}, quantity={}", productId, quantity);

        // This call goes through the full resiliency stack:
        //   RateLimiter → CircuitBreaker → Bulkhead → TimeLimiter → Retry
        ProductDTO product = productFacade.getProduct(productId).get();

        Order order = Order.of(productId, quantity, product);
        orders.put(order.orderId(), order);

        log.info("Order created: id={}, status={}", order.orderId(), order.status());
        return order;
    }

    public List<Order> getAllOrders() {
        return new ArrayList<>(orders.values());
    }

    public List<ProductDTO> getAvailableProducts() {
        return productFacade.getAllProducts();
    }
}
