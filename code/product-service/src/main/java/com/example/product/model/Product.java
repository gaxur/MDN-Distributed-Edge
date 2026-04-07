package com.example.product.model;

import java.math.BigDecimal;

public record Product(
    String id,
    String name,
    String description,
    BigDecimal price,
    int stockQuantity
) {}
