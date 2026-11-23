package com.auramart.catalog.config;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Step 4.6: the S3 client (upload, delete) and the presigner (time-limited download URLs).
 * The same code talks to real S3 or to a local S3 server; only the settings differ.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImageProperties.class)
public class S3Config {

    @Bean
    S3Client s3Client(ImageProperties props) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(props.region()))
                .credentialsProvider(credentials(props))
                .serviceConfiguration(s3Configuration(props));
        if (StringUtils.hasText(props.endpoint())) {
            builder.endpointOverride(URI.create(props.endpoint()));
        }
        return builder.build();
    }

    /** Signing a URL is local work (an HMAC), not a call to S3, so it is cheap to do per response. */
    @Bean
    S3Presigner s3Presigner(ImageProperties props) {
        S3Presigner.Builder builder = S3Presigner.builder()
                .region(Region.of(props.region()))
                .credentialsProvider(credentials(props))
                .serviceConfiguration(s3Configuration(props));
        if (StringUtils.hasText(props.endpoint())) {
            builder.endpointOverride(URI.create(props.endpoint()));
        }
        return builder.build();
    }

    /** Path style (host/bucket/key) for local servers; virtual-host style (bucket.host/key) on AWS. */
    private static S3Configuration s3Configuration(ImageProperties props) {
        return S3Configuration.builder().pathStyleAccessEnabled(props.pathStyleAccess()).build();
    }

    /**
     * Local: the static keys from infra/.env. On AWS: no keys at all. The default chain then finds the
     * IAM role of the machine (EC2 instance profile), so no secret is ever stored in code or config.
     */
    static AwsCredentialsProvider credentials(ImageProperties props) {
        if (StringUtils.hasText(props.accessKey())) {
            return StaticCredentialsProvider.create(AwsBasicCredentials.create(props.accessKey(), props.secretKey()));
        }
        return DefaultCredentialsProvider.builder().build();
    }
}
