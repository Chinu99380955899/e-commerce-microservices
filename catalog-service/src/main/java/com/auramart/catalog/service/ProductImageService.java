package com.auramart.catalog.service;

import com.auramart.catalog.cache.CacheKeys;
import com.auramart.catalog.config.ImageProperties;
import com.auramart.catalog.domain.Product;
import com.auramart.catalog.dto.ProductResponse;
import com.auramart.catalog.image.ImageStorage;
import com.auramart.catalog.image.ImageType;
import com.auramart.catalog.mapper.ProductMapper;
import com.auramart.catalog.repository.ProductRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Step 4.6: one image per product, in S3.
 *
 * Upload order, and why:
 * <ol>
 *   <li>Check the file and the product first, so nothing is uploaded for a request that will fail.</li>
 *   <li>Upload to S3 with NO database transaction open. An upload can take seconds; holding one of the
 *       20 pooled connections that long would starve every other request.</li>
 *   <li>Point the product at the new key in a short transaction (TransactionTemplate: a transaction in
 *       code, because an @Transactional method called from this class would skip the Spring proxy).</li>
 *   <li>After the commit, delete the old object. If the transaction failed instead, delete the NEW
 *       object, so a failed request leaves nothing behind in the bucket.</li>
 * </ol>
 * Each upload gets a new random key, so a cached URL never shows a newer image under an old name.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductImageService {

    private final ProductRepository repository;
    private final ProductMapper mapper;
    private final ImageStorage storage;
    private final TransactionTemplate transaction;
    private final ImageProperties props;

    @Caching(evict = {
            @CacheEvict(cacheNames = CacheKeys.PRODUCT, key = "#id"),
            @CacheEvict(cacheNames = {CacheKeys.PRODUCT_LIST, CacheKeys.PRODUCT_SEARCH}, allEntries = true)})
    public ProductResponse upload(UUID id, byte[] bytes) {
        if (bytes.length == 0) {
            throw ProductErrors.invalidImage("file must not be empty");
        }
        if (bytes.length > props.maxSize().toBytes()) {
            throw ProductErrors.imageTooLarge(props.maxSize().toBytes());
        }
        ImageType type = ImageType.detect(bytes)
                .orElseThrow(() -> ProductErrors.invalidImage("file must be a JPEG, PNG or WebP image"));
        if (repository.findByIdAndActiveTrue(id).isEmpty()) {
            throw ProductErrors.productNotFound(id);
        }

        String key = "products/" + id + "/" + UUID.randomUUID() + "." + type.extension();
        storage.put(key, bytes, type.contentType());

        Swap swap;
        try {
            swap = transaction.execute(status -> {
                Product product = repository.findByIdAndActiveTrue(id)
                        .orElseThrow(() -> ProductErrors.productNotFound(id));
                String previousKey = product.getImageKey();
                product.setImageKey(key);
                product.setUpdatedAt(Instant.now());
                return new Swap(previousKey, product);
            });
        } catch (RuntimeException ex) {
            // The product never pointed at the new object (deleted meanwhile, or a concurrent change won).
            deleteQuietly(key);
            throw ex;
        }

        if (swap.previousKey() != null) {
            deleteQuietly(swap.previousKey());
        }
        return mapper.toResponse(swap.product());
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = CacheKeys.PRODUCT, key = "#id"),
            @CacheEvict(cacheNames = {CacheKeys.PRODUCT_LIST, CacheKeys.PRODUCT_SEARCH}, allEntries = true)})
    public void deleteImage(UUID id) {
        String previousKey = transaction.execute(status -> {
            Product product = repository.findByIdAndActiveTrue(id)
                    .orElseThrow(() -> ProductErrors.productNotFound(id));
            if (product.getImageKey() == null) {
                throw ProductErrors.imageNotFound(id);
            }
            String key = product.getImageKey();
            product.setImageKey(null);
            product.setUpdatedAt(Instant.now());
            return key;
        });
        deleteQuietly(previousKey);
    }

    /**
     * Nothing points at the object any more, so a failed delete does not break the request. The object
     * just stays in the bucket (gap G18: a cleanup job would remove such orphans).
     */
    private void deleteQuietly(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException ex) {
            log.warn("Could not delete image object {}: {}", key, ex.getMessage());
        }
    }

    private record Swap(String previousKey, Product product) {
    }
}
