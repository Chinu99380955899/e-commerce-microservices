package com.auramart.auth.web;

import com.auramart.auth.dto.UserResponse;
import com.auramart.auth.service.AuthService;
import com.auramart.common.error.BusinessException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Step 5.3: an admin-only endpoint, guarded by method security on the token's roles. */
@RestController
@RequestMapping("/api/v1/auth/users")
@RequiredArgsConstructor
public class UserAdminController {

    private static final int MAX_PAGE_SIZE = 100;

    private final AuthService auth;

    @GetMapping
    @PreAuthorize("hasRole('admin')")
    public List<UserResponse> list(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException("validation-error", HttpStatus.BAD_REQUEST, "Validation failed",
                    "page must be 0 or more and size between 1 and " + MAX_PAGE_SIZE);
        }
        return auth.list(page, size);
    }
}
