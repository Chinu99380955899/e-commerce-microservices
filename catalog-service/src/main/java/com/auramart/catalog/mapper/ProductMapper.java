package com.auramart.catalog.mapper;

import com.auramart.catalog.domain.Product;
import com.auramart.catalog.dto.ProductRequest;
import com.auramart.catalog.dto.ProductResponse;
import com.auramart.catalog.image.ImageStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Converts between the database shape (Product) and the API shape (DTOs).
 * Keeping this in one class means the conversion rules live in one place.
 */
@Component
@RequiredArgsConstructor
public class ProductMapper {

    private final ImageStorage images;

    public Product toEntity(ProductRequest request) {
        Product product = new Product();
        product.setSku(request.sku());
        product.setName(request.name());
        product.setDescription(request.description());
        product.setCategory(request.category().toLowerCase());
        product.setBrand(request.brand());
        product.setPrice(request.price());
        product.setCurrency(request.currency().toUpperCase());
        product.setStockQuantity(request.stockQuantity());
        return product;
    }

    /**
     * Copies the editable fields onto an existing product.
     * The SKU is deliberately not copied: a product's SKU never changes.
     */
    public void applyUpdate(ProductRequest request, Product product) {
        product.setName(request.name());
        product.setDescription(request.description());
        product.setCategory(request.category().toLowerCase());
        product.setBrand(request.brand());
        product.setPrice(request.price());
        product.setCurrency(request.currency().toUpperCase());
        product.setStockQuantity(request.stockQuantity());
    }

    /**
     * The image URL is signed here, so it is valid for 60 minutes from now. Cached responses carry it
     * too; CacheConfig checks at startup that a URL always outlives the cache entry holding it.
     */
    public ProductResponse toResponse(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getSku(),
                product.getName(),
                product.getDescription(),
                product.getCategory(),
                product.getBrand(),
                product.getPrice(),
                product.getCurrency(),
                product.getStockQuantity(),
                product.getStockQuantity() > 0,
                product.getUpdatedAt(),
                product.getImageKey() == null ? null : images.presignedUrl(product.getImageKey()));
    }
}
