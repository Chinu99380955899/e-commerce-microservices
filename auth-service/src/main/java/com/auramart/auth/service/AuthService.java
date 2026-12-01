package com.auramart.auth.service;

import com.auramart.auth.domain.Role;
import com.auramart.auth.domain.User;
import com.auramart.auth.dto.LoginRequest;
import com.auramart.auth.dto.RegisterRequest;
import com.auramart.auth.dto.UserResponse;
import com.auramart.auth.repository.UserRepository;
import com.auramart.auth.service.AccessTokenService.IssuedToken;
import com.auramart.auth.service.RefreshTokenService.IssuedRefreshToken;
import com.auramart.auth.service.RefreshTokenService.Rotation;
import com.auramart.common.error.BusinessException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/** Steps 5.1, 5.2 and 5.4: sign-up, sign-in, refresh and logout. */
@Service
public class AuthService {

    private static final String EMAIL_UNIQUE_CONSTRAINT = "users_email_key";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenService accessTokens;
    private final RefreshTokenService refreshTokens;
    private final AccessTokenBlocklist blocklist;
    private final Clock clock;
    /**
     * A real BCrypt hash of a random password. Sign-in with an unknown email is checked against it, so
     * it takes as long as a wrong password: the response time does not reveal which emails exist.
     */
    private final String timingDummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, AccessTokenService accessTokens,
            RefreshTokenService refreshTokens, AccessTokenBlocklist blocklist, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        this.blocklist = blocklist;
        this.clock = clock;
        this.timingDummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /** Self-service sign-up always creates a shopper; admins are made by an admin (or the bootstrap). */
    @Transactional
    public SignedIn register(RegisterRequest request) {
        requireBcryptLength(request.password());
        User user = newUser(normaliseEmail(request.email()), request.password(), request.displayName().trim(),
                Set.of(Role.SHOPPER));
        if (users.existsByEmail(user.getEmail())) {
            throw AuthErrors.emailTaken();
        }
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            // Two sign-ups with the same email at the same moment: the unique constraint decides.
            if (String.valueOf(ex.getMostSpecificCause().getMessage()).contains(EMAIL_UNIQUE_CONSTRAINT)) {
                throw AuthErrors.emailTaken();
            }
            throw ex;
        }
        return signIn(user);
    }

    @Transactional
    public SignedIn login(LoginRequest request) {
        Optional<User> found = users.findByEmail(normaliseEmail(request.email()));
        // Always run BCrypt, even for an unknown email (see timingDummyHash).
        boolean passwordMatches = passwordEncoder.matches(request.password(),
                found.map(User::getPasswordHash).orElse(timingDummyHash));
        if (found.isEmpty() || !passwordMatches || !found.get().isEnabled()) {
            throw AuthErrors.invalidCredentials();
        }
        return signIn(found.get());
    }

    /** noRollbackFor: a detected token reuse revokes the family and fails; the revocation must stay. */
    @Transactional(noRollbackFor = BusinessException.class)
    public SignedIn refresh(String rawRefreshToken) {
        if (!StringUtils.hasText(rawRefreshToken)) {
            throw AuthErrors.invalidRefreshToken();
        }
        Rotation rotation = refreshTokens.rotate(rawRefreshToken);
        User user = users.findById(rotation.userId())
                .filter(User::isEnabled)
                .orElseThrow(AuthErrors::invalidRefreshToken);
        return new SignedIn(user, accessTokens.issue(user), rotation.next());
    }

    /** Ends the sign-in: the refresh family is revoked, and the access token (if given) is blocklisted. */
    @Transactional
    public void logout(String rawRefreshToken, Jwt accessToken) {
        if (StringUtils.hasText(rawRefreshToken)) {
            refreshTokens.revokeFamilyOf(rawRefreshToken);
        }
        if (accessToken != null) {
            blocklist.revoke(accessToken.getId(), accessToken.getExpiresAt());
        }
    }

    @Transactional(readOnly = true)
    public UserResponse me(UUID userId) {
        return users.findById(userId).map(UserResponse::from).orElseThrow(() -> AuthErrors.userNotFound(userId));
    }

    @Transactional(readOnly = true)
    public List<UserResponse> list(int page, int size) {
        return users.findAll(PageRequest.of(page, size, Sort.by("createdAt"))).map(UserResponse::from).getContent();
    }

    /** Used by the startup bootstrap too, so every account is created the same way. */
    User newUser(String email, String password, String displayName, Set<Role> roles) {
        Instant now = clock.instant();
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setDisplayName(displayName);
        user.setRoles(new HashSet<>(roles));
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return user;
    }

    static String normaliseEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** BCrypt reads only the first 72 bytes. A longer password (e.g. many emoji) is refused, not cut. */
    private static void requireBcryptLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw AuthErrors.passwordTooLong();
        }
    }

    private SignedIn signIn(User user) {
        return new SignedIn(user, accessTokens.issue(user), refreshTokens.startFamily(user.getId()));
    }

    public record SignedIn(User user, IssuedToken access, IssuedRefreshToken refresh) {
    }
}
