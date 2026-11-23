package com.auramart.catalog.controller;

import com.auramart.catalog.dto.ProductResponse;
import com.auramart.catalog.service.ProductImageService;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Step 4.6: the product image. PUT replaces it (one image per product), DELETE removes it.
 * The image is read back through the imageUrl field of the product, a pre-signed S3 URL.
 */
@RestController
@RequestMapping("/api/v1/products/{id}/image")
@RequiredArgsConstructor
public class ProductImageController {

    private final ProductImageService service;

    /** multipart/form-data with one part named "file": a JPEG, PNG or WebP image of at most 5 MB. */
    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProductResponse upload(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        return service.upload(id, file.getBytes());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        service.deleteImage(id);
    }
}
