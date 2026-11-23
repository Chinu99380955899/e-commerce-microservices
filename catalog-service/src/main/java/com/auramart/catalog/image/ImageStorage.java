package com.auramart.catalog.image;

/**
 * Where product images live. The service only knows this interface; S3ImageStorage is the real one,
 * and unit tests use an in-memory fake.
 */
public interface ImageStorage {

    /** Stores the bytes under the key, replacing anything already there. */
    void put(String key, byte[] bytes, String contentType);

    /** Removes the object. Removing a key that does not exist is not an error. */
    void delete(String key);

    /** A time-limited download URL. Anyone holding it can download the image until it expires. */
    String presignedUrl(String key);
}
