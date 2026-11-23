package com.auramart.catalog.image;

import com.auramart.catalog.config.ImageProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Local convenience: creates the image bucket on startup if it does not exist yet.
 * On AWS this is switched off (S3_CREATE_BUCKET=false): the bucket is part of the infrastructure
 * (step 4.5), and the service's IAM role is not even allowed to create buckets.
 *
 * Never stops the application: product data still works without S3, only image uploads fail.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ImageBucketInitializer {

    private final S3Client s3;
    private final ImageProperties props;

    @EventListener(ApplicationReadyEvent.class)
    void createBucketIfMissing() {
        if (!props.createBucketIfMissing()) {
            return;
        }
        try {
            if (!bucketExists()) {
                s3.createBucket(request -> request.bucket(props.bucket()));
                log.info("Created image bucket {}", props.bucket());
            }
        } catch (SdkException ex) {
            log.warn("Could not check or create image bucket {}; image uploads fail until S3 is reachable: {}",
                    props.bucket(), ex.getMessage());
        }
    }

    private boolean bucketExists() {
        try {
            s3.headBucket(request -> request.bucket(props.bucket()));
            return true;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw ex;
        }
    }
}
