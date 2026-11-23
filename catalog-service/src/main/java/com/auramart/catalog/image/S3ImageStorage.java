package com.auramart.catalog.image;

import com.auramart.catalog.config.ImageProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Product images in an S3 bucket. The bucket is private: nobody can read an object without a
 * signed request, and the API hands out pre-signed URLs that expire.
 */
@Component
@RequiredArgsConstructor
public class S3ImageStorage implements ImageStorage {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final ImageProperties props;

    @Override
    public void put(String key, byte[] bytes, String contentType) {
        s3.putObject(request -> request
                        .bucket(props.bucket())
                        .key(key)
                        .contentType(contentType)
                        // Every upload gets a new key, so the bytes behind a key never change:
                        // browsers and a CDN may keep them as long as they like.
                        .cacheControl("public, max-age=31536000, immutable"),
                RequestBody.fromBytes(bytes));
    }

    @Override
    public void delete(String key) {
        s3.deleteObject(request -> request.bucket(props.bucket()).key(key));
    }

    @Override
    public String presignedUrl(String key) {
        return presigner.presignGetObject(presign -> presign
                        .signatureDuration(props.urlTtl())
                        .getObjectRequest(get -> get.bucket(props.bucket()).key(key)))
                .url()
                .toString();
    }
}
