package com.auramart.catalog.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * What the client receives. It leaves out internal fields such as version and active.
 *
 * @param imageUrl a pre-signed S3 URL for the product image, valid for 60 minutes, or null when the
 *                 product has no image. Clients must not store it: ask the API again for a fresh one.
 */
public record ProductResponse(
        UUID id,
        String sku,
        String name,
        String description,
        String category,
        String brand,
        BigDecimal price,
        String currency,
        int stockQuantity,
        boolean inStock,
        Instant updatedAt,
        String imageUrl
) {
}
