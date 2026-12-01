package com.auramart.auth.service;

import com.auramart.common.error.BusinessException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The auth service's business errors, worded in one place. Clients check the slug. */
public final class AuthErrors {

    private AuthErrors() {
    }

    static BusinessException emailTaken() {
        return new BusinessException("email-taken", HttpStatus.CONFLICT, "Email already registered",
                "An account with this email already exists.");
    }

    /** The same answer for an unknown email and a wrong password: no way to probe which emails exist. */
    static BusinessException invalidCredentials() {
        return new BusinessException("invalid-credentials", HttpStatus.UNAUTHORIZED, "Invalid email or password",
                "The email or password is wrong.");
    }

    public static BusinessException invalidRefreshToken() {
        return new BusinessException("invalid-refresh-token", HttpStatus.UNAUTHORIZED, "Sign-in expired",
                "Please sign in again.");
    }

    static BusinessException refreshTokenReused() {
        return new BusinessException("refresh-token-reused", HttpStatus.UNAUTHORIZED, "Sign-in ended",
                "This sign-in was used from two places, so it was ended everywhere to protect the account. "
                        + "Please sign in again.");
    }

    static BusinessException userNotFound(UUID id) {
        return new BusinessException("user-not-found", HttpStatus.NOT_FOUND, "User not found",
                "User " + id + " not found");
    }

    static BusinessException passwordTooLong() {
        return new BusinessException("validation-error", HttpStatus.BAD_REQUEST, "Validation failed",
                "password must be at most 72 bytes");
    }
}
