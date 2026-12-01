package com.auramart.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// Scan the shared common-lib package too, so its error handler and request-id filter are registered.
@SpringBootApplication(scanBasePackages = {"com.auramart.auth", "com.auramart.common"})
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}
