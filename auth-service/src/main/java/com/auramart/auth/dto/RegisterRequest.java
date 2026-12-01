package com.auramart.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Sign-up. The password limit is 72 because BCrypt only reads the first 72 bytes of a password;
 * longer ones are refused rather than silently cut.
 */
public record RegisterRequest(
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotBlank @Size(max = 100) String displayName
) {

    /**
     * Trims before validation runs, so " asha@example.com " (a stray space from copy and paste) is
     * accepted. The password is never trimmed: spaces in it are part of it.
     */
    public RegisterRequest {
        email = email == null ? null : email.trim();
        displayName = displayName == null ? null : displayName.trim();
    }
}
