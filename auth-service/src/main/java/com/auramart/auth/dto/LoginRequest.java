package com.auramart.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(@NotBlank String email, @NotBlank String password) {

    /** Same trimming as sign-up, so an email that worked there also works here. */
    public LoginRequest {
        email = email == null ? null : email.trim();
    }
}
