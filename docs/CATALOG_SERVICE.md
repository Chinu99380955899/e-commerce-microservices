# Catalog Service: Complete Guide

This document describes the catalog service end to end: what it owns, how a request moves through it,
the data it stores, every rule it enforces, every endpoint, how it is configured and tested, and what is still missing.

Read this with [CONCEPTS.md](CONCEPTS.md), which explains the general ideas used here.

Status: ✅ built and merged · 🟡 built on a branch, not yet merged · ⬜ planned

---

## 1. Purpose and boundaries

### 1.1 What the catalog service owns

The catalog is the source of truth for **products**: what exists, what it costs, how many are in stock, and whether it is on sale.

| Owns (decides) | Does not own (asks someone else) |
|---|---|
| Product identity (`id`, `sku`) | Customer identity (auth service, later) |
| Name, description, category, brand | Prices charged to a customer (order service, later) |
| Price and currency | Stock reservation during checkout (inventory service, later) |
| Stock quantity as recorded in the catalogue | Order status (order service, later) |
| Soft-delete state (`active`) | AI answers (assistant service, later) |

**Reason for the boundary:** if the catalog also decided orders or stock reservations, a change to checkout would force a change to the catalog. Keeping each service to one area lets teams change them independently.

### 1.2 Scope diagram

```mermaid
flowchart LR
    Shopper -->|browse, get| CAT[Catalog service]
    Admin -->|create, edit, delete| CAT
    AI[AI assistant] -->|search, get| CAT
    ORD[Order service] -->|read price and stock| CAT
    CAT --> DB[(catalog_db<br/>PostgreSQL)]
    CAT -->|cache-aside| RC[(Redis<br/>cache)]
    CAT -->|product images| S3[(S3 bucket<br/>SeaweedFS locally)]
```

---

## 2. Architecture

### 2.1 Package map

```
com.auramart.catalog
├── CatalogServiceApplication   starts Spring, scans com.auramart.catalog and com.auramart.common
├── controller/ProductController HTTP endpoints under /api/v1/products
├── controller/ProductImageController  PUT/DELETE /api/v1/products/{id}/image
├── controller/CategoryController GET /api/v1/categories
├── service/ProductService       business rules, transactions, cache evictions
├── service/ProductLookup        cached read of one product (separate bean, see 6.6)
├── service/ProductImageService  upload order and clean-up for images (see 6.7)
├── service/ProductErrors        the catalog's business errors, worded in one place
├── service/CategoryService      category counts, cached in each pod's memory (see 6.8)
├── repository/CategoryCount     one row of the per-category count query
├── image/ImageStorage           where images live (S3ImageStorage is the real one)
├── image/ImageType              JPEG/PNG/WebP, recognised by their first bytes
├── image/ImageBucketInitializer creates the bucket on startup, locally only
├── repository/ProductRepository database queries, written as method names
├── domain/Product               the stored row (JPA entity)
├── dto/ProductRequest           input shape, with validation rules
├── dto/ProductResponse          output shape, hides internal fields
├── dto/PagedResponse            page wrapper used by the list endpoint
├── mapper/ProductMapper         converts between Product and the DTOs
├── cache/CacheKeys              cache names and key builders
├── cache/SingleFlightRedisCache one request loads a missing key, the others wait (step 4.9)
├── cache/SingleFlightRedisCacheManager creates those caches
├── config/CacheConfig           Redis cache manager: TTLs, serializers, error handler
├── config/S3Config              S3 client and URL presigner
├── config/ImageProperties       catalog.images.* settings
└── config/OpenApiConfig         Swagger / OpenAPI title and version
```

Shared code from `common-lib`: `BusinessException`, `GlobalExceptionHandler`, `RequestIdFilter`.

### 2.2 Layers and their rule

```mermaid
flowchart TB
    HTTP[HTTP request] --> C[Controller<br/>reads input, returns status]
    C --> S[Service<br/>decides allowed or refused]
    S --> R[Repository<br/>reads and writes rows]
    R --> DB[(PostgreSQL)]
    S --- M[Mapper<br/>Product ↔ DTO]
    C --- M
    S -. throws .-> E[BusinessException]
    E --> H[GlobalExceptionHandler]
    H --> J[Standard error JSON]
```

**Rule:** a layer only calls the layer directly below it. The controller never calls the repository.
**Why:** each rule has exactly one place to be changed, and each layer can be tested alone.

---

## 3. Data model

### 3.1 The `products` table

Created by `V1__create_products.sql`, with `currency` corrected by `V2__currency_as_varchar.sql`.

| Migration | What it does |
|---|---|
| `V1__create_products.sql` | The `products` table |
| `V2__currency_as_varchar.sql` | `currency` from `CHAR(3)` to `VARCHAR(3)`, to match the entity |
| `V3__trigram_search.sql` | `pg_trgm` extension and a GIN trigram index on `name` |
| `V4__trigram_search_brand_category.sql` | GIN trigram indexes on `brand` and `category` |
| `V5__list_indexes.sql` | Partial indexes `WHERE active` for the list endpoint, measured with `EXPLAIN ANALYZE` |
| `V6__product_image.sql` | `image_key` column: the S3 key of the product image |

| Column | Type | Constraint | Why |
|---|---|---|---|
| `id` | UUID | primary key | Created by the service, so the ID is known before the save |
| `sku` | VARCHAR(64) | NOT NULL, UNIQUE | Business identifier; uniqueness is the database's final guarantee |
| `name` | VARCHAR(200) | NOT NULL | Shown to shoppers |
| `description` | VARCHAR(4000) | NOT NULL | Product details |
| `category` | VARCHAR(80) | NOT NULL | Stored lower-case, used for filtering |
| `brand` | VARCHAR(80) | nullable | Not every product has one |
| `price` | NUMERIC(10,2) | NOT NULL | Exact decimal; never a floating-point type for money |
| `currency` | VARCHAR(3) | NOT NULL | ISO code, stored upper-case (V2 changed it from CHAR) |
| `stock_quantity` | INTEGER | NOT NULL, CHECK ≥ 0 | The database refuses negative stock even if code has a bug |
| `active` | BOOLEAN | NOT NULL, default true | Soft delete |
| `image_key` | VARCHAR(255) | nullable | S3 key of the image, never a URL: URLs are signed per response and expire |
| `version` | BIGINT | NOT NULL, default 0 | Optimistic locking, incremented by Hibernate |
| `created_at` | TIMESTAMPTZ | NOT NULL | Set once on create |
| `updated_at` | TIMESTAMPTZ | NOT NULL | Changed on every update and on delete |

### 3.2 Entity diagram

```mermaid
erDiagram
    PRODUCTS {
        UUID id PK
        VARCHAR sku UK
        VARCHAR name
        VARCHAR description
        VARCHAR category
        VARCHAR brand
        NUMERIC price
        VARCHAR currency
        INTEGER stock_quantity
        BOOLEAN active
        VARCHAR image_key
        BIGINT version
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
    }
```

There are no relationships yet. Orders will reference products by `id` later, which is why soft delete matters: a deleted product must stay resolvable.

---

## 4. API reference

Base path: `/api/v1/products`. All bodies are JSON. Errors use the standard problem format (see section 8).

### 4.1 Endpoints

| Method | Path | Purpose | Success | Errors |
|---|---|---|---|---|
| `GET` | `/api/v1/products` | List active products, paged, optionally by category | 200 | 400 |
| `GET` | `/api/v1/products/search?q=&page=&size=` | Typo-tolerant search on name, brand and category, best match first | 200 | 400 (blank `q`, `q` over 100 characters, bad page or size) |
| `POST` | `/api/v1/products` | Create a product | 201 + `Location` | 400, 409 duplicate-sku |
| `GET` | `/api/v1/products/{id}` | Get one active product | 200 | 400 (bad UUID), 404 |
| `PUT` | `/api/v1/products/{id}` | Replace the editable fields | 200 | 400, 404, 409 concurrent-update |
| `DELETE` | `/api/v1/products/{id}` | Soft-delete a product | 204 | 404 |
| `PUT` | `/api/v1/products/{id}/image` | Upload or replace the image: `multipart/form-data`, one part `file` (JPEG, PNG or WebP, up to 5 MB) | 200 + product | 400 (no file, empty, not an image), 404, 413 file-too-large |
| `DELETE` | `/api/v1/products/{id}/image` | Remove the image | 204 | 404 product-not-found or image-not-found |
| `GET` | `/api/v1/categories` | Categories that have active products, with `productCount`, in key order | 200 | — |

### 4.2 List parameters

| Parameter | Default | Rule |
|---|---|---|
| `category` | none | Optional. Matched after lower-casing |
| `page` | 0 | 0 or more, zero-based |
| `size` | 20 | 1 to 100 |
| `sort` | `name,asc` | `name`, `price` or `createdAt`, with `asc` or `desc` |

Response shape:

```json
{
  "content": [ { "id": "...", "sku": "...", "inStock": true } ],
  "page": { "size": 20, "number": 0, "totalElements": 1, "totalPages": 1 }
}
```

### 4.3 Request body (`ProductRequest`)

| Field | Required | Rule | Message on failure |
|---|---|---|---|
| `sku` | yes | 1–64 chars, pattern `^[A-Z0-9-]+$` | must not be blank / use upper-case letters, digits and dashes |
| `name` | yes | up to 200 | must not be blank |
| `description` | yes | up to 4000 | must not be blank |
| `category` | yes | up to 80 | must not be blank |
| `brand` | no | up to 80 | size must be between 0 and 80 |
| `price` | yes | ≥ 0.00, up to 10 integer digits and 2 decimals | must be greater than or equal to 0.00 |
| `currency` | yes | exactly 3 letters | must be a 3-letter ISO currency code |
| `stockQuantity` | yes | integer ≥ 0 | must be greater than or equal to 0 |
| `expectedUpdatedAt` | no | used only by PUT | — |

**Note:** on PUT, `sku` is still validated, but the stored SKU is used. A product's SKU never changes.

### 4.4 Response body (`ProductResponse`)

`id`, `sku`, `name`, `description`, `category`, `brand`, `price`, `currency`, `stockQuantity`, `inStock`, `updatedAt`, `imageUrl`.

`imageUrl` is a pre-signed S3 URL valid for 60 minutes, or `null` when the product has no image. Clients must not store it (section 6.7).

Hidden on purpose: `version` and `active`. Clients do not need them, and exposing them would couple clients to internal details.

`inStock` is computed: `stockQuantity > 0`.

---

## 5. Business rules

Every rule, where it is enforced, and what happens when it breaks.

| # | Rule | Enforced in | On failure |
|---|---|---|---|
| R1 | A SKU is unique among all products | Service check, then database `UNIQUE` | 409 `duplicate-sku` on both paths: the service check, and the `products_sku_key` violation when two creates race |
| R2 | Stock is never negative | Request validation and database `CHECK` | 400 `validation-error` |
| R3 | Price is never negative and has at most 2 decimals | Request validation and column type `NUMERIC(10,2)` | 400 `validation-error` |
| R4 | Category is stored lower-case | Mapper | — (normalisation, not an error) |
| R5 | Currency is stored upper-case | Mapper | — |
| R6 | Only active products are returned or changed | Repository methods ending in `ActiveTrue` | 404 `product-not-found` |
| R7 | A SKU never changes after creation | Mapper `applyUpdate` ignores it | — |
| R8 | Delete is soft: the row is kept | Service sets `active = false` | — |
| R9 | A stale client copy cannot overwrite newer data | `expectedUpdatedAt` check in service | 409 `concurrent-update` |
| R10 | Two racing saves cannot both succeed | `@Version`, handled in common-lib | 409 `concurrent-update` |
| R11 | Page size is 1 to 100, page is 0 or more | Controller | 400 `validation-error` |
| R12 | Only whitelisted fields can be sorted | Controller | 400 `validation-error` |
| R13 | A product ID must be a valid UUID | Spring conversion, handled in common-lib | 400 `validation-error` |

---

## 6. How each operation works

### 6.1 Create (`POST`)

```mermaid
sequenceDiagram
    participant C as Client
    participant Ctl as Controller
    participant S as Service
    participant R as Repository
    participant DB as PostgreSQL
    C->>Ctl: POST body
    Ctl->>Ctl: @Valid (R2, R3, field rules)
    Ctl->>S: create(request)
    S->>R: existsBySku(sku)?
    R->>DB: SELECT 1 WHERE sku = ?
    alt SKU exists
        S-->>C: 409 duplicate-sku
    else SKU free
        S->>S: map, set id, createdAt, updatedAt
        S->>R: save
        R->>DB: INSERT
        S-->>Ctl: ProductResponse
        Ctl-->>C: 201 + Location
    end
```

**Why the id and timestamps are set in the service:** the business owns those values, and the client must never choose them.

### 6.2 Get one (`GET /{id}`)

The lookup is `findByIdAndActiveTrue`, so an inactive product is treated exactly like a missing one. A non-UUID path value never reaches the service: Spring rejects it first, and the handler answers 400 (R13).

The read goes through Redis first (`ProductLookup`, section 6.6). Only a cache miss reaches the database.

### 6.3 List (`GET`)

```mermaid
flowchart TD
    A[GET with category, page, size, sort] --> B{page ≥ 0?}
    B -- no --> E1[400 validation-error]
    B -- yes --> C{1 ≤ size ≤ 100?}
    C -- no --> E2[400 validation-error]
    C -- yes --> D{sort field and direction allowed?}
    D -- no --> E3[400 validation-error]
    D -- yes --> F{category given?}
    F -- no --> G[findByActiveTrue with Pageable]
    F -- yes --> H[lower-case category, findByActiveTrueAndCategory]
    G --> I[map to ProductResponse, wrap with totals]
    H --> I
```

**Why the checks are in the controller:** these are HTTP inputs. The service receives a `Pageable` that is already valid.

### 6.4 Update (`PUT /{id}`) ✅

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Service
    participant DB as PostgreSQL
    C->>S: PUT with expectedUpdatedAt = T1
    S->>DB: find active product (updatedAt = Tnow)
    alt expectedUpdatedAt given and ≠ Tnow
        S-->>C: 409 concurrent-update (R9)
    else
        S->>S: applyUpdate (SKU untouched), updatedAt = now
        S->>DB: UPDATE at commit, version + 1
        alt another save won the race
            DB-->>C: 409 concurrent-update (R10)
        else
            S-->>C: 200 with new updatedAt
        end
    end
```

**Two checks, two jobs:**
- `expectedUpdatedAt` catches a user saving a copy from an old screen.
- `@Version` catches two requests racing each other in the database.

### 6.5 Delete (`DELETE /{id}`) ✅

Finds an active product, sets `active = false` and `updatedAt = now`, and returns 204. The row is not removed (R8).

After a delete, `GET` returns 404 and the product disappears from lists.

### 6.6 Caching with Redis (Phase 4) 🟡

**What is cached:**

| Cache | Redis key example | Holds | TTL | Removed when |
|---|---|---|---|---|
| `product` | `catalog:product::3f2a…` | One `ProductResponse`, or a "not found" marker | 10 min + 0–2 min random; "not found" 60 s | That product is updated or deleted |
| `productList` | `catalog:productList::bags\|0\|20\|price,asc` | One list page | 10 min + 0–2 min random | Any product is created, updated or deleted |
| `productSearch` | `catalog:productSearch::hedphones\|0\|20\|none` | One search page | 10 min + 0–2 min random | Any product is created, updated or deleted |

Keys are lower-cased (category and query), so `Bags` and `bags` share one entry.

**Read path (cache-aside):**

```mermaid
sequenceDiagram
    participant C as Controller
    participant L as ProductLookup (cache proxy)
    participant R as Redis
    participant DB as PostgreSQL
    C->>L: findActive(id)
    L->>R: GET catalog:product::id
    alt hit
        R-->>C: product (or "not found" marker → 404)
    else miss
        L->>R: SET catalog:lock:product::id token NX PX 3000
        alt got the lock (first request)
            L->>DB: SELECT … WHERE id = ? AND active
            L->>R: SET value with TTL (10–12 min, or 60 s if not found)
            L->>R: delete the lock, only if it still holds our token
            L-->>C: product or 404
        else someone else is loading it
            L->>R: check the lock every 25 ms until it is gone
            L->>R: GET catalog:product::id
            L-->>C: product or 404
        end
    end
```

List and search pages work the same way, with their own keys and locks.

**Write path:** `create`, `update` and `delete` commit first, then evict. Update and delete remove `product::id`. All three clear every list and search page, because a change can move a product onto or off any page.

**Design decisions, and why:**

| Decision | Why |
|---|---|
| `ProductLookup` is a separate bean | `@Cacheable` works through a Spring proxy. A call from `ProductService` to its own method skips the proxy, so it would never be cached. |
| It returns `Optional` | `Optional.empty()` is cached as "not found" for 60 s (step 4.10). Repeated requests for ids that do not exist stop hitting the database. |
| Random 0–2 min added to each TTL | Entries cached together, for example after a deploy, do not all expire in the same second (step 4.8, cache avalanche). |
| `@Cacheable(sync = true)` with `SingleFlightRedisCache` | Step 4.9, cache stampede: when many requests miss the same key at once, one takes a per-key lock (`SET NX`) and loads it; the rest wait and read what it stored. The lock is in Redis, so this holds across all pods. |
| Lock expires after 3 s; a waiter gives up after 5 s | A crashed pod blocks a key for at most 3 s, then the next request takes over. After 5 s a waiter queries the database itself: a slow answer beats an error. |
| Value stored before the lock is released; release checks our token | Whoever sees the lock gone also sees the value. A load slower than 3 s cannot delete a lock that someone else took after ours expired. |
| A subclass of `RedisCache`, not Spring's built-in `sync` | The built-in path passes a null value to the TTL rule, which would give every entry the 60 s "not found" TTL. Staying a `RedisCache` also keeps Spring Boot's cache metrics. |
| Cache advice runs outside the transaction (`@EnableCaching(order = LOWEST_PRECEDENCE - 1)`) | A hit never borrows a DB connection. The evict happens after the commit, so the next reader sees the new row. |
| `immediateWrites()` on the cache writer | Spring Data Redis 4 with Lettuce writes **asynchronously** by default. `@CacheEvict` returned before Redis had deleted anything, so the next read could still get the old page, and a slow put could even land after the evict. A test caught it. |
| `SCAN`, not `KEYS`, to clear a cache | `KEYS` blocks Redis while it walks every key. |
| One typed JSON serializer per cache | Readable in `redis-cli`, no Java class names stored, and a renamed class cannot break old entries. A hit returns byte-for-byte the same JSON as a database read (checked). |
| `CacheErrorHandler` logs and carries on | The cache only makes things faster. If Redis is down, requests are answered from the database. |
| Redis timeouts 500 ms, connect 1 s | A dead Redis fails fast instead of hanging requests. |

**Measured (step 4.4):** p50 of the full HTTP request with `curl` on a laptop. A "miss" deleted the key first; a "hit" repeated the same request.

| Request | 22 products: miss → hit | 1,000,000 products: miss → hit |
|---|---|---|
| Get by id | 23 → 4 ms | 20 → 5 ms |
| List, one category, sorted by price | 25 → 4 ms | 41 → 5 ms |
| List, all, sorted by name | — | 46 → 5 ms |
| Search `hedphones` | 23 → 4 ms | **645 → 5 ms** |

About 4–5 ms is the floor of this measurement (starting `curl` plus the HTTP round trip), so every hit is as fast as the tool can show. The 645 ms search miss is two queries: the page, and a `COUNT` with the same `WHERE` (G13).

**Hit rate (step 4.13):** `GET /actuator/metrics/cache.gets?tag=cache:product&tag=result:hit` (and `result:miss`) for each cache. Target in production: above 90%.

**Stampede (step 4.9):** 50 identical search requests at the same moment, for a term nobody had searched, on 1,000,000 products: all 50 returned 200, the database was queried **once** (`cache.puts` +1; `cache.gets` 50 misses then 49 hits), and the whole burst took about as long as one search. With the lock switched off in a test run, every request queried the database (20 out of 20).

**Checked by hand:** with Redis stopped, get by id, list and search still return 200 from the database, about 0.5 s slower: one Redis timeout (G14). After Redis starts again, cached entries are back, because Redis saves to disk (AOF).

### 6.7 Product images in S3 (Phase 4, steps 4.6–4.7) 🟡

One image per product. `PUT /api/v1/products/{id}/image` uploads or replaces it; `DELETE` removes it. Every product response carries it as `imageUrl`, a pre-signed URL that expires.

**Upload path:**

```mermaid
sequenceDiagram
    participant A as Admin
    participant S as ProductImageService
    participant S3 as S3 (SeaweedFS locally)
    participant DB as PostgreSQL
    A->>S: PUT /products/{id}/image (part "file")
    S->>S: at most 5 MB; type from the first bytes: JPEG, PNG or WebP
    S->>DB: does the product exist? (nothing is uploaded for a missing one)
    S->>S3: PUT products/{id}/{random}.png, with no database transaction open
    S->>DB: short transaction: image_key = new key, updatedAt = now
    alt the transaction failed
        S->>S3: DELETE the new object, so nothing is left behind
    else committed
        S->>S3: DELETE the old object
        S-->>A: 200, product with a freshly signed imageUrl
    end
```

**Design decisions, and why:**

| Decision | Why |
|---|---|
| The row stores the S3 key; the URL is signed for each response | A key never expires; a URL must. Signing is local work (an HMAC), not a call to S3 |
| Private bucket, pre-signed GET URLs valid 60 minutes | Nobody can list or read the bucket; a URL opens one object for one hour |
| `CacheConfig` checks the URL lifetime at startup | Cached responses carry URLs. A cache entry lives at most 12 minutes, so a 60-minute URL still has at least 48 when served. The app refuses to start if someone breaks that |
| File type from the first bytes ("magic number"); SVG refused | The file name and `Content-Type` are claims. An HTML file served as `text/html` from our bucket would run scripts (stored XSS); SVG can carry scripts too |
| The upload runs outside the database transaction | A slow upload must not hold one of the 20 pooled connections. The short update uses `TransactionTemplate` (a transaction in code), because an `@Transactional` method called from the same class skips the Spring proxy |
| A new random key for every upload; `Cache-Control: immutable` | A URL never shows a different picture later, so browsers and a future CDN may cache it for good |
| Upload and delete evict the product and every page from the cache | The next read shows the new image at once (tested) |
| On AWS: no access keys anywhere | With no keys configured, `DefaultCredentialsProvider` finds the EC2 instance's IAM role. Keys exist only for the local server |
| The bucket is created on startup only locally | Set `S3_CREATE_BUCKET=false` on AWS: the bucket is infrastructure (step 4.5), and the service's role should not be allowed to create buckets |
| Soft delete keeps the image | The row is kept for undo and for orders; so is its picture |

**Local S3 (step 4.7): SeaweedFS instead of LocalStack.** Since March 2026 LocalStack needs an account token, and MinIO's community edition is archived. SeaweedFS 4.52 (Apache 2.0) runs in Compose on port 8333, and with one admin identity from environment variables it checks every signature: the tests show that unsigned, tampered and expired URLs get 403. Two traps found while setting it up:
- Credentials given in an `-s3.config` file failed to load ("no signing key found for STS service"), and the server then **allowed anonymous access**. Environment-variable credentials work.
- In `server` mode it ignores `-master.telemetry=false`. Compose maps `telemetry.seaweedfs.com` to `127.0.0.1` inside the container, so nothing leaves it.

The service code is plain AWS SDK v2 with an endpoint setting, so moving to LocalStack (with a token) or to real S3 is configuration only.

**Frontend:** `ProductArt` shows the photo and falls back to the drawn illustration if it cannot load (for example, an expired URL). The admin edit page has an image card that uploads as soon as a file is chosen. It puts the returned product in the query cache at once, so the form's `expectedUpdatedAt` moves on and the next save is not a false conflict.

**Checked by hand (curl and the browser, real app):** upload 200; download through `imageUrl` 200 `image/png`, byte-for-byte the uploaded file; the same URL without its signature 403; a 6 MB upload 413 `file-too-large` from the servlet limit; the product page and the catalogue card show the photo, and products without one keep their illustration.

### 6.8 Category counts in a local cache (Phase 4, step 4.12) 🟡

`GET /api/v1/categories` returns `[{ "key": "bags", "productCount": 3 }, …]`. The database counts in one `GROUP BY` over the V5 partial index, instead of the browser loading every product to count them (which the home page used to do).

**Two cache levels in one service:**

| | Products, lists, search | Category counts |
|---|---|---|
| Where | Redis, shared by all pods | Each pod's own memory (Caffeine) |
| Lifetime | 10–12 min | 60 s |
| After a change | Evicted for every pod at once | Cleared on the pod that made the change; other pods may be up to 60 s behind (G22) |
| Why | Must be right at once (prices, stock) | Tiny, the same for everyone, and a minute-old count is fine on a home page; memory is faster than any network call |

How it is wired: a second cache manager (`localCacheManager`, Caffeine) next to Redis. Redis is `@Primary`, so every existing `@Cacheable` still uses it, and `CategoryService` names the local one. `sync = true` makes one request per pod recount when the minute is up. Cached objects are kept as they are, not serialised, so the list is unmodifiable.

**Measured on 1,000,000 products:** the count takes 110–168 ms (a parallel index-only scan). Uncached, every home-page view would pay that; cached, each pod pays it once a minute. Through HTTP, cached answers take about 4 ms. `cache.gets{cache=categories}` shows hits and misses like the Redis caches.

**Frontend:** the home page uses the endpoint for "Shop by category", and "Under ₹1,500" now reads one page sorted by price (24 products) instead of the whole catalogue. A test checks that the home page never pages through all products.

---

## 7. Concurrency

| Problem | Example | Mechanism | Result |
|---|---|---|---|
| Stale screen | Admin A edits from a page loaded 10 minutes ago, after Admin B changed the price | `expectedUpdatedAt` in service | 409, reload and retry |
| Racing saves | Two requests change the stock at the same instant | `@Version` in database | One succeeds, the other gets 409 |
| Duplicate creates | Two requests create the same SKU at once | `UNIQUE` on `sku`; `create` flushes inside a try and maps the `products_sku_key` violation | 409 `duplicate-sku`, not a 500 |
| Stale cache after a write | A product is read from Redis right after it was changed | Evict after commit, and wait for Redis to confirm (`immediateWrites`) | The next read goes to the database and sees the change |
| Read racing a write | A reader misses, reads the old row, and stores it just after the writer's evict | Not handled yet (G15) | Old data can live in the cache until its TTL ends |
| Cache stampede | 500 requests miss the same expired entry in one second | Per-key `SET NX` lock in Redis (`SingleFlightRedisCache`) | One database query; the others wait for its result |

**Precision gotcha:** `expectedUpdatedAt` is compared as an exact instant. Clients must send back the exact string from the last read, not a value they rounded or rebuilt.

---

## 8. Errors

Every error is an RFC 9457 problem. The `type` field is `https://auramart.dev/problems/<slug>`.

| Slug | HTTP | Title | Raised by |
|---|---|---|---|
| `duplicate-sku` | 409 | Duplicate SKU | Service, create |
| `product-not-found` | 404 | Product not found | Service, get, update, delete |
| `concurrent-update` | 409 | Concurrent update | Service (stale timestamp), handler (version conflict) |
| `validation-error` | 400 | Validation failed | Controller (paging and sort), handler (`@Valid` fields, bad UUID, missing `file` part), image service (empty file, not an image) |
| `image-not-found` | 404 | Image not found | Image service, delete image |
| `file-too-large` | 413 | File too large | Image service (over 5 MB), handler (the servlet's multipart limit) |

Example, bad UUID:

```json
{
  "type": "https://auramart.dev/problems/validation-error",
  "title": "Validation failed",
  "status": 400,
  "detail": "One or more fields are invalid.",
  "errors": { "id": "must be a valid UUID" }
}
```

The error handling lives in `common-lib`, so the catalog code only throws `BusinessException` or lets Spring's own exceptions bubble up.

---

## 9. Defence in depth: where each rule is checked

A rule is worth more when it is checked more than once. The catalog checks most rules in four places.

| Rule | 1. Request | 2. Service | 3. Mapper | 4. Database |
|---|---|---|---|---|
| Price ≥ 0, 2 decimals | ✅ `@DecimalMin`, `@Digits` | — | — | ✅ `NUMERIC(10,2)` |
| Stock ≥ 0 | ✅ `@Min(0)` | — | — | ✅ `CHECK` |
| SKU unique | — | ✅ `existsBySku` | — | ✅ `UNIQUE` |
| Category lower-case | — | ✅ filter | ✅ store | — |
| Only active visible | — | ✅ repository method | — | — |

**Why more than one layer:** the request check gives the friendliest message. The database check protects against bugs and against other programs writing to the table.

---

## 10. Configuration

| Setting | Value | Why |
|---|---|---|
| `server.port` | 8082 | Fixed port in the service plan |
| `spring.datasource.url` | `${CATALOG_DB_URL:jdbc:postgresql://localhost:5435/catalog_db}` | Matches the Compose port mapping; set `CATALOG_DB_URL` to use `catalog_perf` |
| `spring.datasource.username` | `${POSTGRES_USER:auramart}` | Env var with a default |
| `spring.datasource.password` | `${POSTGRES_PASSWORD}` | **No default.** A missing password fails at startup |
| `spring.datasource.hikari.maximum-pool-size` | 20 | Connections per pod, from the system design |
| `spring.datasource.hikari.connection-timeout` | 3000 ms | An exhausted pool fails fast instead of hanging for 30 s |
| `spring.threads.virtual.enabled` | true | Java 21 virtual threads; the pool, not threads, limits DB work |
| `spring.flyway.enabled` | true | Flyway creates and changes the schema |
| `spring.jpa.hibernate.ddl-auto` | validate | Hibernate checks the schema, never changes it |
| `spring.jpa.open-in-view` | false | The DB session ends with the service method; no hidden lazy queries |
| `spring.data.redis.host` / `port` | `${REDIS_HOST:localhost}` / `${REDIS_PORT:6380}` | The Compose Redis is published on **6380**: a Redis installed natively on Windows owns `127.0.0.1:6379` and answered instead of the container |
| `spring.data.redis.timeout` / `connect-timeout` | 500 ms / 1 s | A slow or dead Redis fails fast; the request falls back to the database |
| `management.endpoints.web.exposure.include` | `health,info,metrics` | `metrics` shows the cache hit rate; `env` and `beans` stay closed |
| `catalog.images.endpoint` | `${S3_ENDPOINT:http://localhost:8333}` | Local SeaweedFS; empty on AWS |
| `catalog.images.access-key` / `secret-key` | `${S3_ACCESS_KEY:}` / `${S3_SECRET_KEY:}` | From `infra/.env` locally; **empty on AWS**, where the IAM role is used |
| `catalog.images.bucket` | `${S3_BUCKET:auramart-product-images}` | Bucket names are global on AWS: set a unique one there |
| `catalog.images.region` / `path-style-access` | `${AWS_REGION:us-east-1}` / `${S3_PATH_STYLE:true}` | Path style (`host/bucket/key`) for local servers; `false` on AWS |
| `catalog.images.url-ttl` | 60m | Lifetime of a pre-signed URL; must outlive cache entries (checked at startup) |
| `catalog.images.max-size` | 5MB | Largest image accepted |
| `catalog.images.create-bucket-if-missing` | `${S3_CREATE_BUCKET:true}` | Local convenience; `false` on AWS |
| `spring.servlet.multipart.max-file-size` / `max-request-size` | 5MB / 6MB | Bigger uploads are refused while the request is read, before they fill memory |

**API docs:** Swagger UI at `http://localhost:8082/swagger-ui.html`, OpenAPI JSON at `/v3/api-docs` (springdoc 3.0.3, the line for Spring Boot 4.0).

**Demo data:** `infra/seed/catalog-dev-seed.sql` adds 21 products to `catalog_db` (safe to re-run). `infra/seed/catalog-1m-products.sql` loads 1,000,000 products into a separate `catalog_perf` database; the file header has the commands.

**Running it:**

```bash
# 1. databases up
cd infra
docker compose up -d

# 2. secrets for this terminal (PowerShell), values from infra/.env
$env:POSTGRES_PASSWORD = "<value from infra/.env>"
$env:S3_ACCESS_KEY = "<value from infra/.env>"
$env:S3_SECRET_KEY = "<value from infra/.env>"

# 3. build the shared library, then run the service
cd ..
mvn -pl common-lib install -DskipTests
mvn -pl catalog-service spring-boot:run
```

**Health check:** `GET http://localhost:8082/actuator/health` should return `{"status":"UP"}`.

---

## 11. Testing

| Test | Type | What it proves |
|---|---|---|
| `ProductServiceTest.listReturnsOnePageWithTheRightTotals` | Unit | Paging totals come back correctly |
| `ProductServiceTest.listFiltersByCategoryAndNormalisesItToLowerCase` | Unit | Category is lower-cased before the query |
| `ProductServiceTest.updateChangesEditableFieldsButNeverTheSku` | Unit | Update changes fields, never the SKU |
| `ProductServiceTest.updateRefusesWhenTheClientsCopyIsStale` | Unit | Stale timestamp gives `concurrent-update` |
| `ProductServiceTest.deleteHidesTheProductWithoutRemovingTheRow` | Unit | Soft delete keeps the row |
| `ProductServiceTest.deleteOfAMissingProductIsNotFound` | Unit | Missing product gives `product-not-found` |
| `ProductServiceTest.createTurnsARacedDuplicateSkuIntoConflict` | Unit | A `products_sku_key` violation becomes 409 `duplicate-sku` |
| `ProductServiceTest.searchTrimsTheQueryAndEscapesLikeWildcards` | Unit | `%` and `_` typed by a user cannot match everything |
| `ProductServiceTest.getActiveOfAMissingProductIsNotFound` | Unit | Get of a missing product gives `product-not-found` |
| `CatalogServiceApplicationTests` | Startup | The app starts and all migrations match the entity |
| `ProductApiIntegrationTest` (11 tests) | Integration, Testcontainers | Real HTTP and real PostgreSQL: create and get, duplicate SKU, validation, bad UUID, stale and fresh update, delete, typo search on name and brand, blank search, bad sort, OpenAPI docs |
| `ProductImageIntegrationTest` (8 tests) | Integration, Testcontainers (SeaweedFS) | Upload, then download through the URL: same bytes, `image/png`; the bucket is private (unsigned URL 403) and signatures are checked (tampered 403); an expired URL gets 403; replacing an image deletes the old object; delete removes object and URL, a second delete is `image-not-found`; HTML disguised as a PNG is refused and nothing is stored; no `file` part is a validation error; an unknown product is 404 and nothing is stored |
| `ProductImageServiceTest` (7 tests) | Unit | Upload order and clean-up with an in-memory bucket: the old object goes after success; the new one goes when the commit fails; a non-image, a too-large file and an unknown product store nothing; delete; `image-not-found` |
| `ImageTypeTest` (3 tests) | Unit | JPEG, PNG and WebP recognised by their bytes; HTML, SVG, GIF, empty and cut-short files refused |
| `CacheConfigTest` | Unit | An image URL lifetime shorter than a cache entry's life is refused at startup |
| `GlobalExceptionHandlerTest` (common-lib, 2 tests) | Unit | The servlet's size limit becomes 413 `file-too-large`; a missing part becomes 400 with `errors.file` |
| Frontend: `ProductArt.test`, `images.test`, `ProductFormPage.test` (8 tests) | Vitest | Photo shown, illustration as fallback when it fails to load; the same file rules as the server; the edit page uploads the chosen file and shows the result, and refuses a GIF without uploading |
| `CategoryApiIntegrationTest` (2 tests) | Integration, Testcontainers | Counts only active products per category; the answer comes from memory (a row inserted behind the cache is not counted) until a product change on this pod clears it |
| Frontend: `HomePage.test` (2 tests) | Vitest | Category counts come from `/categories`; the home page never loads the whole catalogue |
| `SingleFlightRedisCacheTest` (6 tests) | Integration, Testcontainers | 20 concurrent misses run a slow loader once; 20 concurrent `getActive` calls through the real service store the product once; a crashed lock holder only delays the others; a waiter reads the database itself after the maximum wait; a failed load releases the lock; values stored under the lock keep their own TTL. Checked that 4 of the 6 fail when the lock is switched off |
| `ProductCacheIntegrationTest` (6 tests) | Integration, Testcontainers | Real Redis. A row changed directly in the database (behind the cache) still shows the old value, which proves the answer came from Redis; then update, delete and create evict it. Also: TTL 10–12 min with jitter, "not found" TTL ≤ 60 s, a repeated miss counts as a cache hit, list and search pages are cleared on writes |

Run with: `mvn -pl catalog-service -am test`. **Docker must be running**: `TestcontainersConfiguration` starts a throwaway `pgvector/pgvector:pg17`, a `redis:7.4` and a `chrislusf/seaweedfs:4.52` container, so the tests need neither the Compose containers nor any secret.

**Checked by hand:** the frontend (`npm run dev:real` with `.env.real.local` pointing at 8082) lists real products and finds "Wireless Noise Cancelling Headphones" for `hedphones`.

**Not yet tested:** the `@Version` lock under truly concurrent saves (needs two threads; planned with the inventory concurrency test in Phase 6).

---

## 12. Known gaps

Fixed: G1 (raced duplicate SKU now 409), G4 (one not-found helper), G6 (search, step 3.8), G7 (Testcontainers tests, 3.10), G8 (Swagger, 3.11), G9 (frontend connected, 3.12), and the index, pool and seed parts of G10 (3.14 to 3.16), and G17 (stampede protection, step 4.9).

| # | Gap | Effect today | Fix |
|---|---|---|---|
| G2 | A second delete of the same product returns 404 | Acceptable, but worth knowing | Keep, and document it as the chosen behaviour |
| G3 | The `expectedUpdatedAt` comparison is exact | A client that rounds the timestamp gets a false conflict | Document the precision, or compare to the millisecond |
| G5 | No authentication: anyone can create, change or delete | Not safe for real use | Auth service (Phase 5) |
| G10 | No read replica | All reads hit the primary | Step 3.13, after the replica in Compose (step 1.5) |
| G11 | `catalog-service` parent is Spring's starter, not `auramart-parent` | Versions are not shared with other modules | Align the parent POM |
| G12 | Short words with a dropped letter miss: `sonra` does not find "Sonora" (score 0.55, threshold 0.6) | Some typos return nothing | Lower `pg_trgm.word_similarity_threshold` for the search, and measure the extra noise |
| G13 | A search term that matches tens of thousands of rows is slow: `hedphones` takes 286 ms per query on 1M generated rows, 645 ms per request (page + count) | The first search for a term is slow; repeats come from the cache in about 5 ms | GiST trigram index with `<<->` distance ordering, so Postgres reads only the top matches; consider an estimated count |
| G14 | While Redis is down, every request waits for one Redis timeout (500 ms) | About 0.5 s extra per request; correct answers, but slow under load | Circuit breaker around the cache (Resilience4j), so Redis is skipped after a few failures |
| G15 | Cache-aside race: a reader that read the old row just before a write commits can store it just after the evict | Rare stale data, up to 12 minutes | Delayed second evict, or versioned entries; step 4.11 (evict on `ProductUpdated` events) narrows it |
| G16 | An evict that fails while Redis is down is lost, and Redis keeps old entries across a restart (AOF) | After an outage, changes made during it can show old data for up to 12 minutes | Evict from the `ProductUpdated` event with retries (step 4.11), or flush the catalog keys when Redis comes back |
| G18 | If deleting a replaced image fails (S3 down), the old object stays in the bucket | Orphan objects cost a little storage | A nightly job that deletes objects no row points at, or an S3 lifecycle rule |
| G19 | Uploads pass through the service | Each upload uses up to 5 MB of service memory and bandwidth | Pre-signed PUT: the browser uploads straight to S3, the service only signs, checks and records the key |
| G20 | Images are served straight from S3, with a new signature in every response | No CDN caching: every new URL is a new cache key | CloudFront in front of the bucket (step 11.10), with signed cookies or public image paths |
| G22 | The category counts live in each pod's memory: a change clears only the pod that made it | Other pods may show counts up to 60 s old | Clear them from the `ProductUpdated` event (step 4.11), or accept it (it is a home-page count) |
| G23 | The admin dashboard still loads every product to compute its numbers | Slow and heavy with a large catalogue | A stats endpoint computed by SQL (`count`, `sum(price * stock)`, …) |
| G24 | Cart lines look up their category in the whole catalogue (for the icon) | Same, on the cart page | Carry the category in cart lines (order-service, Phase 6) |
| G21 | The demo-mode upload (MSW) has no automated test | In Vitest, jsdom's `File` and Node's `fetch` do not mix, so a multipart body cannot reach the mock server | Only type-checked; the real multipart path is covered by `ProductImageIntegrationTest` |

---

## 13. Next steps, in order

1. Commit and merge steps 4.6–4.7 (product images) and 4.12 (category counts); tests green.
2. Phase 5: auth-service and the API gateway.
3. Step 4.5, when you have an AWS account: a bucket, and an IAM policy that allows only `s3:GetObject`, `s3:PutObject` and `s3:DeleteObject` on it. Until Phase 11 the local SeaweedFS is enough.
4. Step 4.11 waits for Kafka (Phase 7). Step 1.5 then 3.13 (read replica) can be done any time.
5. Optional tuning: G12 to G24.

Each later service follows the same pattern: contract, migration, entity, DTOs, mapper, repository, service, controller, tests, then documentation like this one.
