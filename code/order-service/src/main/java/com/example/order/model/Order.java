package com.example.order.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Order(
    String orderId,
    String productId,
    int quantity,
    BigDecimal totalPrice,
    String status,
    Instant createdAt,
    String note
) {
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
