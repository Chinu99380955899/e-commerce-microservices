package com.auramart.catalog.service;

import com.auramart.catalog.cache.CacheKeys;
import com.auramart.catalog.config.CacheConfig;
import com.auramart.catalog.dto.CategoryResponse;
import com.auramart.catalog.repository.ProductRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step 4.12: the category counts, kept in each pod's own memory (Caffeine) for 60 seconds.
 *
 * Why a local cache here, when products use Redis: the answer is tiny, the same for everyone, and a
 * count that is up to a minute old is fine on a home page. Memory is faster than any network call,
 * and Redis is spared one more hot key. The price: each pod has its own copy, so after a change other
 * pods may show the old counts for up to 60 s. Products, which must be right at once, stay in Redis.
 */
@Service
@RequiredArgsConstructor
public class CategoryService {

    private final ProductRepository repository;

    /** sync = true: when the minute is up, one request recounts and the others on this pod wait for it. */
    @Cacheable(cacheNames = CacheKeys.CATEGORIES, cacheManager = CacheConfig.LOCAL_CACHE_MANAGER,
            key = "'all'", sync = true)
    @Transactional(readOnly = true)
    public List<CategoryResponse> list() {
        return repository.countActiveByCategory().stream()
                .map(count -> new CategoryResponse(count.category(), count.productCount()))
                .toList();   // unmodifiable: a local cache hands out the same object to every caller
    }
}
