-- Step 5.1: accounts and roles. UUIDs as BINARY(16): half the size of text, and Hibernate's
-- default for java.util.UUID on MySQL. DATETIME(6), not TIMESTAMP: no year-2038 limit and no
-- time-zone conversion by MySQL (the app writes UTC, see hibernate.jdbc.time_zone).
CREATE TABLE users (
    id            BINARY(16)   NOT NULL PRIMARY KEY,
    email         VARCHAR(254) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    display_name  VARCHAR(100) NOT NULL,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    CONSTRAINT users_email_key UNIQUE (email)
);

CREATE TABLE user_roles (
    user_id BINARY(16)  NOT NULL,
    role    VARCHAR(20) NOT NULL,
    PRIMARY KEY (user_id, role),
    CONSTRAINT user_roles_user_fk FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

-- Step 5.4: refresh tokens. Only a SHA-256 hash of each token is stored, so a copy of this table
-- cannot be used to sign in. Every token of one sign-in shares a family_id: reusing an old token
-- revokes the whole family (token theft detection).
CREATE TABLE refresh_tokens (
    id          BINARY(16)  NOT NULL PRIMARY KEY,
    user_id     BINARY(16)  NOT NULL,
    family_id   BINARY(16)  NOT NULL,
    token_hash  VARCHAR(64) NOT NULL,
    expires_at  DATETIME(6) NOT NULL,
    used_at     DATETIME(6) NULL,
    revoked_at  DATETIME(6) NULL,
    created_at  DATETIME(6) NOT NULL,
    CONSTRAINT refresh_tokens_hash_key UNIQUE (token_hash),
    CONSTRAINT refresh_tokens_user_fk FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX refresh_tokens_family_idx (family_id)
);
