package com.auramart.auth.domain;

import java.util.Locale;

/** What an account may do. Stored as SHOPPER/ADMIN; tokens carry the lower-case form ("shopper"). */
public enum Role {
    SHOPPER,
    ADMIN;

    /** The value in the token's "roles" claim, the same names the frontend already uses. */
    public String claim() {
        return name().toLowerCase(Locale.ROOT);
    }
}
