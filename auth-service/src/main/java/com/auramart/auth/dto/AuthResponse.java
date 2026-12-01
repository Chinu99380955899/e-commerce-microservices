package com.auramart.auth.dto;

/**
 * The answer to register, login and refresh. The refresh token is not here: it travels only in an
 * httpOnly cookie, out of reach of page scripts.
 *
 * @param expiresIn seconds until the access token expires
 */
public record AuthResponse(String accessToken, String tokenType, long expiresIn, UserResponse user) {
}
