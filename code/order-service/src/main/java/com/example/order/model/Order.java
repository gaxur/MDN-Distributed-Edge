package com.example.order.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Represents an order in the system.
 */

public record Order( // record class for immutability and concise syntax (avoids implementing manually Constructor, getters, ...)
    String orderId,
    String productId,
    int quantity,
    BigDecimal totalPrice,
    String status,
    Instant createdAt,
    String note
) {
    /**
     * Creates a new Order instance based on the provided product information (using the factory method pattern).
     *
     * @param productId The ID of the product being ordered
     * @param quantity The number of units ordered
     * @param product The product details (used for pricing and availability)
     * @return A new Order instance
     */

    public static Order of(String productId, int quantity, ProductDTO product) {
        BigDecimal total = product.price().multiply(BigDecimal.valueOf(quantity));
        String status = product.available() ? "CONFIRMED" : "PENDING_PRODUCT_INFO";
        String note = product.available()
            ? null
            : "Product info unavailable — order queued for review";

        return new Order(
            UUID.randomUUID().toString(),
            productId,
            quantity,
            total,
            status,
            Instant.now(),
            note
        );
    }
}
