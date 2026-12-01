# Concepts and Reasons

This document explains **what we built, why each decision was made, and where to find it in the code**.
Read it alongside the code: each section names the file where the concept is used.

Status key: ✅ built and merged · 🟡 built, not yet merged · ⬜ planned

---

## 1. Feature scope

### 1.1 What the system is

An e-commerce platform for a single store, built as small services that talk through events.
Shoppers browse, search, buy and track orders. Admins manage the catalogue. An AI assistant answers shopping questions.

### 1.2 Scope in a diagram

```mermaid
flowchart LR
    subgraph Shopper
        B[Browse / search]
        C[Cart and checkout]
        O[Track orders]
        A[Ask the AI assistant]
    end
    subgraph Admin
        M[Manage products and stock]
    end
    subgraph Services
        CAT[catalog-service ✅]
        INV[inventory-service ⬜]
        ORD[order-service ⬜]
        PAY[payment ⬜ simulated]
        NOT[notification-service ⬜]
        AI[ai-assistant-service ⬜]
        AUTH[auth-service ⬜]
    end
    B --> CAT
    M --> CAT
    C --> ORD
    ORD --> INV
    ORD --> PAY
    ORD --> NOT
    O --> ORD
    A --> AI
    AI --> CAT
    AI --> ORD
    AUTH -. login and roles .-> CAT
    AUTH -. login and roles .-> ORD
```

### 1.3 Scope boundaries

| In scope | Out of scope (for now) |
|---|---|
| Product catalogue, search, admin editing | Real payments, shipping, tax, returns |
| Cart, checkout as a saga, order tracking | Multiple currencies and languages |
| Shopper and admin roles | Native mobile apps |
| AI assistant that answers from real data | Training our own AI model |

**Why draw the boundary?** A project without boundaries never finishes. Anything outside scope goes in a backlog, not into the current change.

### 1.4 Where each feature stands

```mermaid
flowchart TD
    P0[Phase 0 setup ✅] --> P1[Phase 1 infrastructure ✅ partial]
    P1 --> P2[Phase 2 common-lib ✅ mostly]
    P2 --> P3[Phase 3 catalog ✅ CRUD, search, tests · ⬜ read replica]
    P3 --> P4[Phase 4 ✅ Redis cache, stampede lock · 🟡 images in S3, category counts · ⬜ 4.5 AWS, 4.11 events]
    P4 --> P5[Phase 5 🟡 auth-service · ⬜ gateway, frontend sign-in]
    P5 --> P6[Phase 6 inventory and orders ⬜]
    P6 --> P7[Phase 7 Kafka saga ⬜]
    P7 --> P8[Phase 8 notifications ⬜]
    P8 --> P9[Phase 9 AI assistant ⬜]
    P9 --> P10[Phase 10 observability ⬜]
    P10 --> P11[Phase 11 deploy ⬜]
```

---

## 2. Architecture

### 2.1 Layers inside one service

```mermaid
flowchart TB
    REQ[HTTP request] --> F[RequestIdFilter<br/>common-lib]
    F --> C[Controller<br/>HTTP in, HTTP out]
    C --> S[Service<br/>business rules]
    S --> R[Repository<br/>database access]
    R --> DB[(PostgreSQL)]
    S -. throws .-> E[BusinessException]
    E --> H[GlobalExceptionHandler<br/>common-lib]
    H --> RESP[Standard error JSON]
```

**Reason:** each layer has one job. You change a rule in the service, a URL in the controller, or a query in the repository, and the other layers stay untouched.

### 2.2 A request, step by step

```mermaid
sequenceDiagram
    participant Client
    participant Filter as RequestIdFilter
    participant Ctrl as ProductController
    participant Svc as ProductService
    participant Repo as ProductRepository
    participant DB as PostgreSQL

    Client->>Filter: POST /api/v1/products (X-Request-Id?)
    Filter->>Ctrl: request tagged with ID
    Ctrl->>Ctrl: @Valid checks ProductRequest
    Ctrl->>Svc: create(request)
    Svc->>Repo: existsBySku?
    Repo->>DB: SELECT ... WHERE sku = ?
    DB-->>Repo: false
    Svc->>Repo: save(product)
    Repo->>DB: INSERT
    Svc-->>Ctrl: ProductResponse
    Ctrl-->>Client: 201 Created + Location
```

**Failure path:** if `existsBySku` is true, the service throws `BusinessException`, and the handler returns 409 with the standard body. The controller never sees the error.

---

## 3. Concepts

Each concept follows the same pattern: **what**, **why**, **where**, **mistake to avoid**.

### 3.1 Layered architecture ✅
- **What:** controller → service → repository, with the entity and DTOs kept apart.
- **Why:** rules are testable without a web server, and storage can change without touching the API.
- **Where:** `catalog-service/.../controller`, `service`, `repository`.
- **Mistake to avoid:** putting `if` business rules in the controller, or SQL in the service.

### 3.2 DTO vs entity ✅
- **What:** the **entity** (`Product`) is the database row. The **DTO** (`ProductRequest`, `ProductResponse`) is the API shape.
- **Why:** the API can stay stable while the table changes. Internal fields such as `version` and `active` never leak to clients.
- **Where:** `domain/Product.java`, `dto/`.
- **Mistake to avoid:** returning the entity from a controller. A lazy-loaded relation then runs queries during JSON writing, and a new column is exposed without anyone deciding it should be.

### 3.3 Mapper ✅
- **What:** a class that converts between entity and DTO, in one place.
- **Why:** conversion rules (lower-case the category, upper-case the currency) live in one spot, not scattered.
- **Where:** `mapper/ProductMapper.java`.
- **Note:** MapStruct can generate this later. Write it by hand first so you understand what it generates.

### 3.4 Bean Validation ✅
- **What:** annotations such as `@NotBlank`, `@Size`, `@Pattern`, `@DecimalMin`, `@Digits` on the DTO fields. `@Valid` on the controller parameter runs them.
- **Why:** bad input is rejected before any business code or database call runs.
- **Where:** `dto/ProductRequest.java`, `controller/ProductController.java`.
- **Mistake to avoid:** validating only in the frontend. The backend must check again, because any client can send anything.

### 3.5 RFC 9457 Problem Details ✅
- **What:** a standard JSON shape for errors: `type`, `title`, `status`, `detail`, plus extra fields such as `errors`.
- **Why:** every service and client handles failures the same way. The `type` URL is for code; `title` and `detail` are for people.
- **Where:** `common-lib/.../error/GlobalExceptionHandler.java`, and the contract in `API_CONTRACT.md`.
- **Mistake to avoid:** returning a plain string like `"error"`. Clients then have to parse text, which breaks when the wording changes.

### 3.6 Global exception handling ✅
- **What:** `@RestControllerAdvice` with `@ExceptionHandler` methods. One class turns exceptions into responses for every controller.
- **Why:** the error format is decided in one place, and controllers stay free of `try/catch`.
- **Where:** `GlobalExceptionHandler.java`.
- **Mistake to avoid:** letting an exception escape without a handler. The default is a 500 with a body that leaks framework details.

### 3.7 Business exceptions ✅
- **What:** `BusinessException` carries a stable `slug`, an HTTP status, a title and a detail.
- **Why:** service code says "this is a 404" without knowing about HTTP. The slug is the code clients branch on.
- **Where:** `common-lib/.../error/BusinessException.java`.
- **Rule:** the slug is a public contract. Never rename it after release.

### 3.8 Request ID and MDC ✅
- **What:** each request gets an `X-Request-Id` (reused if safe, created otherwise). It is stored in MDC so every log line includes it.
- **Why:** one ID finds every log line of one request. Across services it becomes the thread that connects a whole checkout.
- **Where:** `common-lib/.../web/RequestIdFilter.java`.
- **Mistake to avoid:** forgetting `MDC.remove`. Servlet threads are reused, so the next request would log with the old ID.

### 3.9 Servlet filter and `OncePerRequestFilter` ✅
- **What:** a filter sits in front of the controllers and can read or change every request. `OncePerRequestFilter` guarantees it runs once even on internal forwards.
- **Why:** cross-cutting work (IDs, logging, security) belongs in one place, not in every controller.
- **Where:** `RequestIdFilter.java`.
- **Mistake to avoid:** doing slow or blocking work in a filter. It runs on every request.

### 3.10 Component scanning ✅
- **What:** Spring finds `@Component`, `@Service`, `@RestController` and similar classes by scanning packages.
- **Why:** shared code in `com.auramart.common` is registered only if the application scans that package.
- **Where:** `CatalogServiceApplication.java`: `scanBasePackages = {"com.auramart.catalog", "com.auramart.common"}`.
- **Mistake to avoid:** a handler in a package nobody scans. It silently does nothing, and errors come back as 500.

### 3.11 Constructor injection ✅
- **What:** dependencies are `final` fields passed through the constructor. Lombok's `@RequiredArgsConstructor` writes the constructor.
- **Why:** the dependency is required and visible, and a test can pass a fake without Spring.
- **Where:** `ProductController`, `ProductService`.
- **Mistake to avoid:** `@Autowired` on a field. It hides dependencies and makes tests harder.

### 3.12 Flyway migrations ✅
- **What:** SQL files named `V1__…`, `V2__…`, run once each, in order, and recorded in a table.
- **Why:** every environment gets the same schema. The history of the schema is in Git.
- **Where:** `catalog-service/src/main/resources/db/migration/`.
- **Rule:** **never edit a migration that has run.** Flyway stores a checksum; a changed file fails on every database that applied it. Add a new version instead. We did this with `V2`.

### 3.13 `ddl-auto = validate` ✅
- **What:** Hibernate checks that the table matches the entity, and never changes the schema.
- **Why:** two tools must not both change one schema. Flyway owns the schema.
- **Where:** `application.properties`.
- **Lesson:** this check found our `CHAR` vs `VARCHAR` mismatch at startup, which is exactly what it is for.

### 3.14 JPA entity and mapping ✅
- **What:** `@Entity`, `@Table`, `@Column` link a Java class to a table. `BigDecimal` is used for money.
- **Why:** `double` cannot represent 0.10 exactly, so money must use `BigDecimal`.
- **Where:** `domain/Product.java`.

### 3.15 Optimistic locking (`@Version`) ✅
- **What:** each row has a version number. A save succeeds only if the version in the database is still the one the save was built on. Otherwise the save fails.
- **Why:** two people editing the same product cannot silently overwrite each other.

```mermaid
sequenceDiagram
    participant A as Admin A
    participant B as Admin B
    participant DB as Database (version 5)
    A->>DB: read product (version 5)
    B->>DB: read product (version 5)
    A->>DB: save, WHERE version = 5 → OK, now version 6
    B->>DB: save, WHERE version = 5 → 0 rows updated
    DB-->>B: OptimisticLockingFailure → 409 concurrent-update
```

- **Where:** `Product.java` (`@Version`), `GlobalExceptionHandler.handleOptimisticLock`.

### 3.16 `expectedUpdatedAt` (client-side check) 🟡
- **What:** the client sends the `updatedAt` it last read. If the product changed since, the update is refused.
- **Why:** it protects against stale edits from a user's screen, which the database version alone cannot see.
- **Difference from 3.15:** 3.15 catches two saves racing in the database. `expectedUpdatedAt` catches a user saving a copy from an old screen.
- **Where:** `ProductRequest.expectedUpdatedAt`, `ProductService.update`.

### 3.17 Transactions ✅
- **What:** `@Transactional` makes a method's database work all-or-nothing. Reads use `readOnly = true`.
- **Why:** half-saved data is worse than a clear failure. `readOnly` lets the database optimise reads.
- **Where:** `ProductService`.
- **Note:** JPA tracks managed entities and writes changes at commit. That is why `update` needs no explicit `save()`. This is called *dirty checking*.

### 3.18 Soft delete ✅ (🟡 for delete endpoint)
- **What:** `active = false` instead of removing the row.
- **Why:** orders can still refer to the product, history survives, and mistakes can be undone.
- **Where:** `Product.active`, `ProductService.delete`.

### 3.19 Paging and sorting ✅
- **What:** `page` (0-based), `size` (1 to 100), and `sort` from a whitelist of fields.
- **Why:** no request returns the whole table. The whitelist stops clients forcing slow sorts on unindexed columns.
- **Where:** `ProductController.list`, `PagedResponse`.

### 3.20 HTTP methods and status codes ✅
| Action | Method | Success | Common errors |
|---|---|---|---|
| Create | POST | 201 + Location | 400, 409 |
| Read one | GET | 200 | 404 |
| List | GET | 200 | 400 |
| Update | PUT | 200 | 400, 404, 409 |
| Delete (soft) | DELETE | 204 | 404 |

- **PUT is idempotent:** sending the same update twice leaves the same result.
- **Why 201 for create:** it says "something new exists", and `Location` says where.
- **Why 204 for delete:** the work is done and there is nothing to return.

### 3.21 Shared library (`common-lib`) ✅
- **What:** code every service needs: the error format, the request ID filter.
- **Why:** consistency across services without copying code.
- **Rule:** keep it small. Only put a class here if every service needs it.
- **Trade-off:** `spring-tx` was added to map the 409 conflict, so `common-lib` now depends on a Spring transaction package.

### 3.22 Maven multi-module ✅
- **What:** a parent `pom.xml` lists modules and sets versions once.
- **Why:** services cannot drift to different versions. One build compiles `common-lib` before the services that use it.
- **Where:** root `pom.xml`, each module's `pom.xml`.

### 3.23 Lombok ✅
- **What:** generates getters, setters and constructors at compile time.
- **Why:** less boilerplate to read. `optional` in the POM stops it being passed to services.
- **Requires:** annotation processing enabled in IntelliJ, or the editor shows false errors.

### 3.24 Docker Compose and healthchecks ✅
- **What:** four databases described in one file. Each has a healthcheck that proves it accepts connections.
- **Why:** one command builds the environment, and "running" is not the same as "ready".
- **Where:** `infra/docker-compose.yml`.
- **Lessons learned:**
  - Host ports can clash with software already on your laptop. We moved PostgreSQL to 5435.
  - Volumes keep data. `down -v` deletes it.
  - A changed password in `.env` does not change an existing database.

### 3.25 Secrets handling ✅
- **What:** passwords come from `infra/.env` and from environment variables. `.env` is git-ignored.
- **Why:** secrets must never reach GitHub. Config without a default fails loudly when a secret is missing.
- **Check:** `git check-ignore -v infra/.env`.

### 3.26 Git workflow ✅
- **What:** `main` is protected. One branch per change. Pull requests. Conventional Commits (`feat(...)`, `fix(...)`).
- **Why:** nothing reaches `main` without review, and history explains itself.
- **Mistake to avoid:** branching from a branch that is not merged. Always branch from `main`, and check `git log main..HEAD` before opening a pull request.

### 3.27 Testing layers ✅
| Layer | What it checks | Tool | Example |
|---|---|---|---|
| Unit | One class, dependencies faked | JUnit, Mockito | `ProductServiceTest` |
| Filter | HTTP-level rule without a server | Spring mocks | `RequestIdFilterTest` |
| Application | The app starts with a real database | Spring Boot test | `CatalogServiceApplicationTests` |
| Integration | Real HTTP, real PostgreSQL and Redis in throwaway containers | Testcontainers, MockMvc | `ProductApiIntegrationTest`, `ProductCacheIntegrationTest` |
| Manual | The running service over HTTP | `curl` | timings, Redis stopped, JSON from cache vs database |

### 3.28 Observability (Actuator) 🟡
- **What:** `/actuator/health` reports whether the service is up and ready. `/actuator/metrics` shows numbers such as `cache.gets` (hits and misses).
- **Why:** platforms and load balancers use health to restart or hold back traffic; metrics show whether a change actually helped.
- **Rule:** expose only what you need. `env` and `beans` must stay closed.

### 3.29 Cache-aside with Spring Cache 🟡
- **What:** read the cache first; on a miss read the database and store the answer. Writes change the database, then remove (evict) the cached copy. `@Cacheable` does the read side, `@CacheEvict` the write side.
- **Why:** most catalogue traffic is reads of the same products and pages. A Redis hit costs about 5 ms at the HTTP level; a search miss on 1M rows costs 645 ms.
- **Where:** `ProductLookup.findActive`, `ProductService` (`list`, `search`, `create`, `update`, `delete`), `config/CacheConfig`.
- **Mistake to avoid:** calling a `@Cacheable` method from the same class. The call does not pass through the Spring proxy, so nothing is cached. That is why `ProductLookup` is its own bean.

### 3.30 TTL and jitter 🟡
- **What:** every entry expires after a time to live (TTL): here 10 minutes plus a random 0–2 minutes.
- **Why:** the TTL limits how long stale data can survive if an evict is missed. The random part stops entries written together from expiring together and hitting the database in one burst (a cache **avalanche**).
- **Where:** `CacheConfig.ttlWithJitter()`.

### 3.31 Negative caching 🟡
- **What:** "this product does not exist" is cached too, for 60 seconds only.
- **Why:** without it, requests for ids that do not exist (bots, old links, attacks) always reach the database: cache **penetration**.
- **Where:** `ProductLookup` returns `Optional`; an empty one is stored as a null marker, and the TTL function gives null values 60 s.

### 3.32 Invalidation and ordering 🟡
- **What:** evict only after the transaction commits, and wait for Redis to confirm.
- **Why:** an evict before the commit lets a reader put the old row straight back. An evict that is sent but not confirmed lets the next read still see the old entry.
- **Where:** `@EnableCaching(order = LOWEST_PRECEDENCE - 1)` puts the cache advice outside the transaction; `immediateWrites()` on the cache writer.
- **Mistake to avoid:** trusting defaults. Spring Data Redis 4 writes asynchronously by default with Lettuce; a test that changed a product and read it straight back caught it.

### 3.33 The cache must not be a single point of failure 🟡
- **What:** if Redis fails, log it and answer from the database (`CacheErrorHandler`). Short Redis timeouts keep the fallback quick.
- **Why:** a cache only makes things faster. Losing it must not make the shop unavailable.
- **Still missing:** a circuit breaker, so a dead Redis is skipped instead of timing out on every request (gap G14).

### 3.34 Port clashes with locally installed software ✅
- **What:** a Redis installed natively on Windows listened on `127.0.0.1:6379`. Docker publishes on `0.0.0.0:6379`, and `localhost` reached the native one first, so the app silently used the wrong Redis.
- **Fix:** publish project containers on unusual host ports (Postgres 5435, Redis 6380).
- **Check:** `netstat -ano | findstr :6379` shows every process listening on a port.

### 3.35 Stampede protection (single flight) ✅
- **What:** when many requests miss the same cache key at once, only one loads it. It takes a lock in Redis (`SET lockKey token NX PX 3000`: set only if absent, expire after 3 s), loads, stores the value, then releases the lock. The others wait until the lock is gone and read the cache.
- **Why:** a popular entry expiring under load would otherwise send hundreds of identical queries to the database at the same moment. Measured: 50 identical searches at once on 1M products, one database query.
- **Where:** `cache/SingleFlightRedisCache`, used by every `@Cacheable(sync = true)`.
- **Mistakes to avoid:** a lock without an expiry (a crashed pod blocks the key forever); deleting a lock without checking it is still yours (after an expiry, someone else may own it, hence the Lua compare-and-delete); releasing the lock before storing the value (waiters would find the lock gone and nothing to read); trusting a concurrency test that never failed (switch the lock off once and watch the test fail).

### 3.36 Object storage and pre-signed URLs 🟡
- **What:** files live in a bucket (S3), not in the database. The bucket is private; the API hands out a **pre-signed URL**: a normal link plus a signature and an expiry (`X-Amz-Expires=3600`). Anyone holding it can download that one object until it expires.
- **Why:** the database stays small and fast, the image traffic goes to S3, and access stays controlled without making the bucket public.
- **Where:** `S3ImageStorage.presignedUrl`, `ProductMapper.toResponse`.
- **Mistake to avoid:** storing the URL. Store the key and sign when answering, or every stored link breaks after an hour. And a URL inside a cached response must outlive the cache entry: `CacheConfig` checks that at startup.

### 3.37 Never trust a file's name or Content-Type 🟡
- **What:** the type of an upload is read from its first bytes (the "magic number": `89 50 4E 47` is PNG, `FF D8 FF` is JPEG), and S3 is told the type that was found.
- **Why:** an attacker can send an HTML page named `cat.png` as `image/png`. Served back as HTML from our domain, its scripts would run in shoppers' browsers (stored XSS). SVG is refused for the same reason.
- **Where:** `ImageType.detect`; the frontend's `checkImageFile` is only a convenience, the server decides.

### 3.38 Keep slow work out of database transactions 🟡
- **What:** upload to S3 first, then open a short transaction to save the key. If the transaction fails, delete the uploaded object.
- **Why:** a transaction holds a pooled connection. An upload that takes seconds inside one would block other requests once the 20 connections are busy.
- **Where:** `ProductImageService.upload`, with `TransactionTemplate` for the short part.

### 3.39 IAM roles, not access keys 🟡
- **What:** on AWS the service gets permissions from the machine's IAM role; the SDK's default credentials chain finds it. There is no access key in code, config or environment.
- **Why:** a key can leak (logs, git, a screenshot) and works from anywhere until someone revokes it. A role's credentials are short-lived and only work on that machine.
- **Where:** `S3Config.credentials`: static keys only when `S3_ACCESS_KEY` is set, which is the local case.

### 3.40 Local stand-ins for cloud services 🟡
- **What:** an S3-compatible server in Docker (SeaweedFS) instead of real S3 during development and tests.
- **Why:** free, offline and repeatable, and the same SDK code runs against both (dev/prod parity).
- **Mistake to avoid:** assuming the stand-in is strict. Prove it: the tests check that unsigned, tampered and expired URLs are refused. One misconfiguration (credentials in a file that failed to load) silently allowed anonymous access.

### 3.41 Two cache levels: local and shared 🟡
- **What:** a local cache lives in each server's memory (Caffeine); a shared cache lives in Redis, the same for every server. The catalog uses both: Redis for products, lists and search; memory for the category counts.
- **Why:** memory is the fastest place, but each server has its own copy, so a change on one server does not reach the others until their copy expires. Shared data that must be right at once goes to Redis; small, rarely changing data that may be a little old goes to memory.
- **Where:** `CacheConfig` (two cache managers, Redis `@Primary`), `CategoryService`.
- **Mistake to avoid:** caching a mutable object locally. Every caller gets the same object, so one caller's change would show up for everyone; cache immutable values (records, unmodifiable lists).

### 3.42 Password hashing (BCrypt) 🟡
- **What:** the database keeps `{bcrypt}$2a$10$…`, never the password. BCrypt is slow on purpose and salts every hash, so a stolen table cannot be reversed with precomputed tables and is slow to guess against.
- **Why:** passwords are reused across sites; a leak here must not expose them.
- **Where:** `SecurityConfig.passwordEncoder` (`DelegatingPasswordEncoder`: the `{bcrypt}` prefix lets the algorithm change later).
- **Mistakes to avoid:** a fast hash (SHA-256) for passwords; passwords longer than 72 bytes (BCrypt silently ignores the rest, so they are refused); different errors or timings for "unknown email" and "wrong password" (they reveal which accounts exist).

### 3.43 JWT, RS256 and JWKS 🟡
- **What:** a JWT is header.claims.signature, base64-encoded and **signed, not encrypted**. RS256 signs with a private key and verifies with the public key, which auth-service publishes as a JWKS at `/.well-known/jwks.json`.
- **Why:** services verify tokens on their own, without calling auth-service, and none of them can forge one.
- **Where:** `AccessTokenService`, `JwtKeyConfig`, `JwksController`.
- **Mistakes to avoid:** personal data in claims; long-lived access tokens (they cannot be recalled); a shared secret (HS256) that every verifier could also sign with.

### 3.44 Refresh tokens: rotation and reuse detection 🟡
- **What:** a long-lived, random, single-use token that buys a new short access token. Each use replaces it; a used one coming back revokes the whole family.
- **Why:** a stolen refresh token is useful only until the real user refreshes, and replaying it ends the session for everyone, which reveals the theft.
- **Where:** `RefreshTokenService` (hash-only storage, `SELECT … FOR UPDATE`).

### 3.45 Cookies and CSRF in a token API 🟡
- **What:** the refresh token travels in an `HttpOnly; SameSite=Strict; Path=/api/v1/auth` cookie; the access token in an `Authorization` header.
- **Why:** HttpOnly keeps it from scripts (XSS); SameSite=Strict keeps other sites from making the browser send it (CSRF), so no CSRF token is needed.
- **Where:** `RefreshCookies`, `SecurityConfig` (stateless, CSRF off).

### 3.46 Transactions that must save and still fail 🟡
- **What:** by default Spring rolls back on any runtime exception. Revoking a family **and** answering 401 needs `@Transactional(noRollbackFor = BusinessException.class)` on every transactional method the exception passes through.
- **Why:** otherwise the revocation silently disappears and the stolen session stays alive.
- **Where:** `RefreshTokenService.rotate`, `AuthService.refresh`; a test proves it ("401 expected, was 200" without it).

### 3.47 Method security 🟡
- **What:** `@EnableMethodSecurity` plus `@PreAuthorize("hasRole('admin')")` on a method; the token's `roles` claim becomes `ROLE_admin`.
- **Why:** the rule sits next to the code it protects and is checked on every call.
- **Where:** `UserAdminController`, `SecurityConfig.rolesConverter`.

---

## 4. Decision log (short)

| Decision | Reason | Alternative we rejected |
|---|---|---|
| Layers over one big class | Testable, changeable | Everything in the controller |
| PostgreSQL for search | Already holds the data; `pg_trgm` is built in | A separate search engine now (extra cost and sync) |
| Soft delete | History and undo | Hard delete |
| Two concurrency checks | Database race and stale screens are different problems | Only one of them |
| Manual mapper first | Learn what MapStruct generates | MapStruct from day one |
| Layer-first packages | Easy to read one feature | Feature-first (we will move when there are many features) |
| Spring Cache annotations on Redis | Little code, and the cache logic stays out of the business rules | Hand-written `GET`/`SET` calls in every method |
| Clear all list and search pages on any write | Always correct, and products change rarely | Working out which pages a change affects |
| Typed JSON per cache | Readable, no class names in Redis | Java serialization, or JSON with `@class` type hints |
| SeaweedFS as local S3 | No account needed, Apache 2.0, checks signatures | LocalStack (needs an account token since March 2026), MinIO (community edition archived) |
| Upload through the service | Simple, and the server checks every byte before storing | Pre-signed PUT straight to S3 (better at scale, gap G19) |
| One image per product, key in the `products` row | All the catalogue needs now | A `product_images` table (several images, ordering) |

---

## 5. Glossary

- **Entity:** a Java class mapped to a database table.
- **DTO:** a class shaped for the API, not for storage.
- **Repository:** the interface that reads and writes rows.
- **Migration:** a versioned SQL file that changes the schema once.
- **Idempotent:** doing the same operation twice gives the same result as doing it once.
- **Saga:** a sequence of steps across services with a way to undo earlier steps on failure.
- **MDC:** per-thread context that logs print automatically.
- **Healthcheck:** a test that proves a service is ready, not just running.
- **Slug:** the stable, machine-readable code for an error type.
- **Cache hit / miss:** the answer was / was not already in the cache.
- **TTL:** time to live; how long a cache entry is kept before it expires.
- **Evict:** remove one entry from the cache so the next read fetches fresh data.
- **Avalanche, penetration, stampede:** many entries expiring at once; requests for data that does not exist; many requests missing the same entry at the same moment.
