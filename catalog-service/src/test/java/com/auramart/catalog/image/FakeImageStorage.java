package com.auramart.catalog.image;

import java.util.LinkedHashMap;
import java.util.Map;

/** In-memory ImageStorage for unit tests: a map instead of a bucket, and predictable URLs. */
public class FakeImageStorage implements ImageStorage {

    public final Map<String, byte[]> objects = new LinkedHashMap<>();

    @Override
    public void put(String key, byte[] bytes, String contentType) {
        objects.put(key, bytes);
    }

    @Override
    public void delete(String key) {
        objects.remove(key);
    }

    @Override
    public String presignedUrl(String key) {
        return "https://images.test/" + key + "?signed";
    }
}
