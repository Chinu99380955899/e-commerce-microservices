# Auth Service: Complete Guide

Accounts, roles, passwords and tokens for AuraMart (Phase 5, steps 5.1–5.4 and 5.9). The API gateway (steps 5.5–5.11) checks the tokens this service issues.

Read this with [CONCEPTS.md](CONCEPTS.md) (sections 3.42–3.47) for the general ideas.

Status: 🟡 built and tested, in review.

---

## 1. Purpose and boundaries

| Owns | Does not own |
|---|---|
| Accounts (email, display name, enabled) | Customer profiles, addresses (order-service) |
| Password hashes | Routing and rate limits (api-gateway) |
| Roles: `shopper`, `admin` | Whether a role may do something in another service (each service decides) |
| Access tokens (JWT) and refresh tokens | |

Every other service knows a user only by the token's `sub` (the user id, a UUID). It is the `X-Customer-Id` the gateway passes on.

---

## 2. Endpoints

Base path `/api/v1/auth`, port 8081.

| Method | Path | Auth | Purpose | Success | Errors |
|---|---|---|---|---|---|
| `POST` | `/register` | none | Create a **shopper** account and sign in | 201 + body + refresh cookie | 400 validation-error, 409 email-taken |
| `POST` | `/login` | none | Sign in | 200 + body + refresh cookie | 400, 401 invalid-credentials |
| `POST` | `/refresh` | refresh cookie | New access token, new refresh cookie (rotation) | 200 | 401 invalid-refresh-token, 401 refresh-token-reused |
| `POST` | `/logout` | cookie, optional bearer | End the sign-in | 204, cookie cleared | — (always 204) |
| `GET` | `/me` | bearer | The signed-in account | 200 | 401 unauthenticated |
| `GET` | `/users?page=&size=` | bearer, **admin** | List accounts | 200 | 401, 403 forbidden |
| `GET` | `/.well-known/jwks.json` | none | The public signing key (JWKS) | 200 | — |

Body of register, login and refresh:

```json
{
  "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6Ilk4Rll1...",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "user": { "id": "bb8c94aa-…", "email": "asha@example.com", "displayName": "Asha Verma", "roles": ["shopper"] }
}
```

The refresh token is **not** in the body. It comes only as a cookie:
`Set-Cookie: auramart_refresh=…; Path=/api/v1/auth; Max-Age=604800; HttpOnly; SameSite=Strict` (plus `Secure` outside local http).

Validation (`RegisterRequest`): email well-formed, at most 254; password 8–72 characters and at most 72 bytes; display name 1–100. Email and display name are trimmed before validation; the password never is.

---

## 3. Tokens

### 3.1 Access token (JWT, RS256, 15 minutes)

```json
{
  "header": { "alg": "RS256", "kid": "Y8FYuF7xNumcuxVDILML2blqD41CKuOjcTtaVJh97Js" },
  "claims": {
    "iss": "auramart-auth", "aud": ["auramart"], "sub": "<user id>",
    "iat": 1764567600, "exp": 1764568500, "jti": "<unique id>",
    "roles": ["shopper"], "name": "Asha Verma"
  }
}
```

- **RS256, not HS256:** only auth-service holds the private key. The gateway and services verify with the public key from `/.well-known/jwks.json` and can never forge a token.
- **`kid`** is the key's thumbprint. A verifier picks the matching key from the JWKS, which allows a new key to be published before the old one retires.
- **No email in the token:** a JWT is signed, not encrypted; anyone holding it can read it.
- **15 minutes:** a stolen access token cannot be recalled, so it must die quickly.

### 3.2 Refresh token (7 days, rotated)

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as auth-service
    participant DB as MySQL
    B->>A: POST /login
    A->>DB: new family F, token T1 (only its SHA-256 hash is stored)
    A-->>B: access token + cookie T1
    B->>A: POST /refresh (cookie T1)
    A->>DB: lock T1, mark used; new token T2 in family F
    A-->>B: access token + cookie T2
    Note over B,A: someone replays the old T1 (a copy was stolen)
    B->>A: POST /refresh (cookie T1)
    A->>DB: T1 already used → revoke every token of family F
    A-->>B: 401 refresh-token-reused
    Note over B,A: now T2 fails too: the thief and the user are both signed out
```

- Only a **SHA-256 hash** is stored. SHA-256 (not BCrypt) is right here: the token is 256 random bits, nothing a dictionary could guess.
- `SELECT … FOR UPDATE` on the token: two refreshes with the same token run one after the other, so the second always sees the first one's "used" mark.
- When reuse is detected, the family is revoked **and** the request fails. The methods use `@Transactional(noRollbackFor = BusinessException.class)`; without it, the exception would roll the revocation back. A test removes it on purpose and fails ("401 expected, was 200").

### 3.3 Logout

1. The refresh family is revoked in MySQL.
2. If a valid access token is sent along, its `jti` goes to Redis (`auth:revoked-jti:<jti>`) for exactly the time it has left. The JWT decoder checks this list, and the gateway will read the same keys.
3. The cookie is deleted (`Max-Age=0`). Logout always answers 204.

If Redis is down, the list check lets tokens through (fails open): a logged-out token then works for at most 15 more minutes.

---

## 4. Data model

`V1__users_roles_refresh_tokens.sql` (MySQL `auth_db`):

| Table | Columns | Notes |
|---|---|---|
| `users` | `id BINARY(16)`, `email` unique, `password_hash`, `display_name`, `enabled`, `version`, `created_at`, `updated_at` | UUIDs as 16 bytes; times as `DATETIME(6)` in UTC (no year-2038 limit) |
| `user_roles` | `user_id`, `role` (`SHOPPER`/`ADMIN`) | Primary key on both; deleted with the user |
| `refresh_tokens` | `id`, `user_id`, `family_id`, `token_hash` unique, `expires_at`, `used_at`, `revoked_at`, `created_at` | Index on `family_id` for revocation |

---

## 5. Security decisions, and why

| Decision | Why |
|---|---|
| BCrypt (`{bcrypt}` prefix via `DelegatingPasswordEncoder`) | Slow on purpose, salted; the prefix allows a later algorithm change without a migration |
| Passwords limited to 72 bytes | BCrypt ignores everything after 72 bytes; longer passwords are refused, not silently cut |
| Same 401 for unknown email and wrong password, and BCrypt runs for both | Neither the message nor the response time reveals which emails have accounts |
| Sign-up creates shoppers only | Nobody can register as admin. The first admin comes from `AUTH_ADMIN_EMAIL`/`AUTH_ADMIN_PASSWORD` on startup |
| Refresh token in an httpOnly, SameSite=Strict cookie limited to `/api/v1/auth` | Page scripts cannot read it (XSS), other sites cannot make the browser send it (CSRF), and it is not sent with every API call |
| Access token kept in memory by the frontend, sent as `Authorization: Bearer` | Short-lived; a page reload gets a new one through the refresh cookie |
| No HTTP session, CSRF protection off | The API authenticates every request by bearer token; the one cookie is protected by SameSite |
| Bearer token ignored on register, login, refresh and logout | An expired token left in the client must not turn sign-in or logout into a 401 |
| 401 and 403 in the problem format (`unauthenticated`, `forbidden`) | Spring Security answers before controllers run, so `ProblemAuthHandlers` writes them like every other error |

---

## 6. Configuration

| Setting | Value | Why |
|---|---|---|
| `server.port` | `${AUTH_PORT:8081}` | Service plan |
| `spring.datasource.url` | `${AUTH_DB_URL:jdbc:mysql://localhost:3306/auth_db}` | Compose MySQL |
| `spring.datasource.password` | `${MYSQL_PASSWORD}` | No default: a missing secret fails at startup |
| `spring.jpa.properties.hibernate.jdbc.time_zone` | UTC | Times are stored as UTC whatever the server's zone |
| `auth.jwt.access-token-ttl` / `refresh-token-ttl` | 15m / 7d | |
| `auth.jwt.private-key-location` | `${AUTH_PRIVATE_KEY:}` | PKCS#8 PEM. Empty: a temporary key per start (logged as a warning) |
| `auth.cookie.secure` | `${AUTH_COOKIE_SECURE:false}` | `true` behind HTTPS |
| `auth.bootstrap-admin.email` / `password` | from `infra/.env` | The first admin |
| `spring.data.redis.port` | `${REDIS_PORT:6380}` | Logout list |

**Running it locally:**

```powershell
# 1. MySQL and Redis
docker compose -f infra/docker-compose.yml --env-file infra/.env up -d mysql redis

# 2. Only once, if the MySQL volume existed before Phase 5 (a new volume runs infra/mysql/init itself)
docker exec auramart-mysql-1 sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "CREATE DATABASE IF NOT EXISTS auth_db; GRANT ALL PRIVILEGES ON auth_db.* TO \`$MYSQL_USER\`@\`%\`;"'

# 3. A signing key (once; infra/keys/ is git-ignored)
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out infra/keys/auth-private.pem

# 4. Set MYSQL_PASSWORD, AUTH_ADMIN_EMAIL, AUTH_ADMIN_PASSWORD, AUTH_PRIVATE_KEY from infra/.env, then
mvn -pl auth-service spring-boot:run
```

Swagger UI: `http://localhost:8081/swagger-ui.html`.

---

## 7. Testing

| Test | Type | What it proves |
|---|---|---|
| `AuthApiIntegrationTest` (11 tests) | Integration, Testcontainers (MySQL 8.4, Redis 7.4) | Register signs in (201, cookie flags, 15-minute token, `/me`); passwords stored only as BCrypt; one account per email whatever the case or spaces; validation errors; wrong password and unknown email get the same answer; refresh rotates and reusing an old token ends the whole sign-in; logout ends refresh and access tokens (Redis entry lives only until the token's expiry); no token is a `unauthenticated` problem; an old token does not block sign-in; only admins list users (bootstrap admin works); the JWKS has only the public key, and it verifies the tokens |
| `PemKeysTest` (2 tests) | Unit | A PKCS#8 PEM loads, the public key is derived, and the key id (thumbprint) is stable |

Checked that the reuse test fails when `noRollbackFor` is removed.

**Checked by hand (curl, real MySQL/Redis):** register 201 with an httpOnly cookie; `/me` 200; JWKS `kid` equals the loaded key's id and has no private part; refresh 200, the old cookie again 401; logout 204, then the same access token 401; the bootstrap admin lists users (200).

---

## 8. Known gaps

| # | Gap | Effect today | Fix |
|---|---|---|---|
| A1 | No per-account protection against password guessing | Only the gateway's per-IP rate limit (step 5.10) slows guessing | Count failures per email; slow down or lock after N |
| A2 | Two tabs refreshing at the same moment look like token reuse | The user is signed out in both tabs | Frontend: one refresh at a time across tabs (`BroadcastChannel`), or a few seconds' grace for the previous token |
| A3 | Used and expired refresh tokens are never deleted | The table grows | Nightly job: delete tokens expired more than a day ago |
| A4 | No email verification, password reset or MFA | Anyone can register any email | Phase 12 polish, or Keycloak (step 5.12) |
| A5 | One signing key, rotated by hand | Rotating means restarting with a new key and briefly rejecting old tokens | Publish the next key in the JWKS before signing with it |
| A6 | No change-password endpoint | The bootstrap admin keeps the `.env` password | `POST /auth/password` |
| A7 | The logout list fails open when Redis is down | A logged-out token works up to 15 more minutes | Accept, or fail closed for admin routes only |

---

## 9. Next steps

1. api-gateway (steps 5.5–5.11): routes, JWT check with the JWKS, `X-Customer-Id`/`X-Roles` from the token, CORS, Redis rate limits that fail open.
2. Catalog: admin role required for product writes and image uploads (from `X-Roles`).
3. Frontend: a password sign-in mode using these endpoints (access token in memory, silent refresh through the cookie).
