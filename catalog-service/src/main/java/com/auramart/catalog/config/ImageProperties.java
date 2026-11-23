package com.auramart.catalog.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Settings for product images in S3 (steps 4.6-4.7), bound from catalog.images.* in application.properties.
 *
 * @param bucket                the bucket that holds the images
 * @param endpoint              a non-AWS S3 endpoint (local SeaweedFS); empty on AWS
 * @param region                the AWS region; any value works for a local server
 * @param pathStyleAccess       true for local servers (host/bucket/key); false on AWS (bucket.host/key)
 * @param accessKey             local only; empty on AWS, where the IAM role is used instead
 * @param secretKey             local only; empty on AWS
 * @param urlTtl                how long a pre-signed image URL stays valid
 * @param maxSize               the largest image accepted
 * @param createBucketIfMissing local convenience; false on AWS, where the bucket belongs to the infrastructure
 */
@ConfigurationProperties(prefix = "catalog.images")
public record ImageProperties(
        String bucket,
        String endpoint,
        String region,
        boolean pathStyleAccess,
        String accessKey,
        String secretKey,
        Duration urlTtl,
        DataSize maxSize,
        boolean createBucketIfMissing) {
}
