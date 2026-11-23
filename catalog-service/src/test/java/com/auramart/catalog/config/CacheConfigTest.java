package com.auramart.catalog.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class CacheConfigTest {

    @Test
    void imageUrlsThatWouldExpireWhileStillCachedAreRefusedAtStartup() {
        // Cache entries live up to 12 minutes; a URL must last 12 + 30 minutes at least.
        assertThatThrownBy(() -> CacheConfig.requireUrlsToOutliveCacheEntries(Duration.ofMinutes(20)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("catalog.images.url-ttl");
        assertThatCode(() -> CacheConfig.requireUrlsToOutliveCacheEntries(Duration.ofMinutes(60)))
                .doesNotThrowAnyException();
    }
}
