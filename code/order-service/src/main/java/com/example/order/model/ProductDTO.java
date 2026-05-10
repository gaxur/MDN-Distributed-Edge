package com.example.order.model;

import java.math.BigDecimal;

/**
 * DTO representing a product fetched from the product-service.
 * When unavailable, the static factory method creates a safe placeholder.
 */

public record ProductDTO( // record class for immutability and concise syntax (avoids implementing manually Constructor, getters, ...)
    String id,
    String name,
    String description,
    BigDecimal price,
    int stockQuantity,
    boolean available
) {
    /**
     * Factory method for fallback scenarios.
     * Returns a safe placeholder instead of failing the entire request.
     */

    public static ProductDTO unavailable(String id) {
        return new ProductDTO(
            id,
            "Product Temporarily Unavailable",
            "This product cannot be loaded at this time.",
            BigDecimal.ZERO,
            0,
            false
        );
    }
}
