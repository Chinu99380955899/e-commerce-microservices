package com.auramart.auth.service;

import com.auramart.auth.config.AuthProperties;
import com.auramart.auth.domain.Role;
import com.auramart.auth.repository.UserRepository;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Creates the first admin on startup, from AUTH_ADMIN_EMAIL / AUTH_ADMIN_PASSWORD (infra/.env), if no
 * admin exists yet. Sign-up can only create shoppers, so without this nobody could ever become admin.
 * The password lives only in the environment, never in a migration or in git.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrap {

    private final UserRepository users;
    private final AuthService authService;
    private final AuthProperties props;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void createFirstAdmin() {
        AuthProperties.BootstrapAdmin admin = props.bootstrapAdmin();
        if (admin == null || !StringUtils.hasText(admin.email()) || !StringUtils.hasText(admin.password())) {
            log.info("No bootstrap admin configured (AUTH_ADMIN_EMAIL / AUTH_ADMIN_PASSWORD)");
            return;
        }
        if (users.existsWithRole(Role.ADMIN)) {
            return;
        }
        String email = AuthService.normaliseEmail(admin.email());
        if (users.existsByEmail(email)) {
            log.warn("Bootstrap admin {} already exists as a non-admin account; not changing it", email);
            return;
        }
        users.save(authService.newUser(email, admin.password(), "Administrator", Set.of(Role.ADMIN, Role.SHOPPER)));
        log.info("Created the first admin account {}", email);
    }
}
