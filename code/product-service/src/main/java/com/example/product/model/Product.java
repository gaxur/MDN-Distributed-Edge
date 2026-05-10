package com.example.product.model;

import java.math.BigDecimal;

/**
 * Represents a product in the system.
 */

public record Product(
    String id,
    String name,
    String description,
    BigDecimal price,
    int stockQuantity
) {}
