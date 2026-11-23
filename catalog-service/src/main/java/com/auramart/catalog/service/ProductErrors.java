package com.auramart.catalog.service;

import com.auramart.common.error.BusinessException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The catalog's business errors, built in one place so every service class words them the same way. */
final class ProductErrors {

    private ProductErrors() {
    }

    static BusinessException productNotFound(UUID id) {
        return new BusinessException("product-not-found", HttpStatus.NOT_FOUND,
                "Product not found", "Product " + id + " not found");
    }

    static BusinessException imageNotFound(UUID id) {
        return new BusinessException("image-not-found", HttpStatus.NOT_FOUND,
                "Image not found", "Product " + id + " has no image");
    }

    static BusinessException invalidImage(String detail) {
        return new BusinessException("validation-error", HttpStatus.BAD_REQUEST, "Validation failed", detail);
    }

    static BusinessException imageTooLarge(long maxBytes) {
        return new BusinessException("file-too-large", HttpStatus.CONTENT_TOO_LARGE, "File too large",
                "The image is larger than " + (maxBytes / (1024 * 1024)) + " MB");
    }
}
