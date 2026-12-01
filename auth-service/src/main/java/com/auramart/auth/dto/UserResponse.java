package com.auramart.auth.dto;

import com.auramart.auth.domain.Role;
import com.auramart.auth.domain.User;
import java.util.List;
import java.util.UUID;

/** An account as clients see it: no password hash, no internal flags. */
public record UserResponse(UUID id, String email, String displayName, List<String> roles) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(),
                user.getRoles().stream().map(Role::claim).sorted().toList());
    }
}
