# VELORA API Contract

Complete reference for every REST endpoint exposed by the VELORA backend (Spring Boot 4.1 / Java 21). Generated from the controllers, DTOs, service layer and `ErrorCode` catalog as of 2026-10-03.

## Conventions

**Base URL:** all paths below are relative to the API root, e.g. `http://localhost:8080` in local dev. Every path already includes the `/api/v1` prefix.

**Authentication:** JWT Bearer tokens, stateless (`Authorization: Bearer <token>`). Three tiers:
- **Public** — no token needed.
- **Authenticated** — any signed-in user (customer or admin).
- **Admin only** — a token whose user has `ROLE_ADMIN`; enforced globally on every `/api/v1/admin/**` path.

Object-level checks (does this order/address/invoice belong to the caller?) happen in the service layer, not the URL. Accessing another customer's resource by id always returns `404 RESOURCE_NOT_FOUND` / `404 ORDER_NOT_FOUND` — never a distinguishable "not yours" response.

**Error shape** — every failure is an RFC 7807 `ProblemDetail`:
```json
{
  "type": "/errors/stock-unavailable",
  "title": "Conflict",
  "status": 409,
  "code": "STOCK_UNAVAILABLE",
  "detail": "Not enough stock available",
  "instance": "/api/v1/orders",
  "timestamp": "2026-08-12T10:04:11Z"
}
```
`code` is the stable contract the Angular client branches on — never parse `detail`. A `400` with `code: VALIDATION_FAILED` additionally carries:
```json
"errors": [ { "field": "email", "message": "must be a well-formed email address" } ]
```

**Applies to every endpoint in this document, not repeated per entry:**
| Status | Code | When |
|---|---|---|
| 400 | `INVALID_REQUEST_BODY` | Malformed JSON, or a field has a type the parser can't accept |
| 400 | `INVALID_PARAMETER` | A query/path parameter has the wrong type or format |
| 401 | `UNAUTHORIZED` | Missing, malformed, or expired Bearer token on a protected endpoint |
| 405 | `METHOD_NOT_ALLOWED` | The path exists but not for this HTTP verb (e.g. `GET /auth/me`, which is a `POST`). `detail` lists the supported methods |
| 403 | `FORBIDDEN` | Authenticated, but lacking the required role |
| 500 | `INTERNAL_ERROR` | Any unhandled exception |

**Codes defined but not returned today.** These exist in the `ErrorCode` catalog, but no code path raises them yet, so the client should not branch on them. What it gets instead:
| Code | What you actually get |
|---|---|
| `UNSUPPORTED_FILE_TYPE` | Image uploads (product, category, portfolio, custom-request attachments) refuse a wrong or fake type with `400 VALIDATION_FAILED`; the `detail` says why |
| `RESERVATION_EXPIRED` | Checkout never expires a held reservation: a line that can't be reserved is `409 STOCK_UNAVAILABLE` |
| `VARIANT_COMBINATION_EXISTS` | The variant generator never errors on a duplicate: `POST /admin/products/{id}/variants` silently skips an existing combination, and `/variants/preview` marks it `alreadyExists: true` with a warning |

**Pagination envelope** — every list endpoint returns `PageResponse<T>`, never a raw array or Spring's native `Page`:
```json
{
  "content": [ /* array of items */ ],
  "page": 0,
  "size": 20,
  "totalElements": 137,
  "totalPages": 7,
  "first": true,
  "last": false,
  "empty": false
}
```

**Rate limits and the client IP:** a few public endpoints are limited per client IP — login, OTP sending, `POST /custom-requests` (10/hour) and `POST /custom-requests/{id}/attachments` (30/hour). Beyond the limit they return `429 RATE_LIMITED`. The client IP is the TCP peer, **except** when that peer is a reverse proxy we run (loopback or a private/link-local address — nginx, or the ngrok agent on a developer machine): then it is taken from `X-Forwarded-For`, read from the right, so each visitor has their own limit instead of the whole site sharing one. A caller on a public address cannot choose its own IP by sending that header. The counters live in memory, per server instance, and reset on restart.

**Money & tax:** every amount is `DECIMAL(19,4)` server-side, serialized as a decimal (shown here as strings for precision, though numeric JSON is also valid — check the actual DTO). Prices are **tax-inclusive**; `taxTotal`/`netTotal` on an order are computed per line then summed, never on the total.

---

## Table of contents

1. [Identity & Authentication](#identity--authentication) — `/api/v1/auth`
2. [Catalog — Storefront](#catalog--storefront) — `/api/v1/products`, `/categories`, `/brands`, `/variants`, `/search/suggestions`
3. [Catalog — Admin](#catalog--admin) — `/api/v1/admin/products`, `/variants`, `/categories`, `/brands`, `/attributes`
4. [Cart & Checkout](#cart--checkout) — `/api/v1/cart`, `/api/v1/orders`
5. [Orders](#orders) — `/api/v1/me/orders`, `/api/v1/admin/orders`
6. [Customers & Addresses](#customers--addresses) — `/api/v1/me/addresses`, `/api/v1/admin/customers`
7. [Inventory — Admin](#inventory--admin) — `/api/v1/admin/inventory`
8. [Invoices](#invoices) — `/api/v1/admin/invoices`, `/api/v1/me/invoices`
9. [Shipping & Geography](#shipping--geography) — `/api/v1/shipping`, `/api/v1/geo`, `/api/v1/admin/shipping`
10. [Custom Requests](#custom-requests) — `/api/v1/custom-requests`, `/api/v1/me/custom-requests`, `/api/v1/admin/custom-requests`
11. [Portfolio](#portfolio) — `/api/v1/portfolio`, `/api/v1/admin/portfolio`
12. [Dashboard](#dashboard) — `/api/v1/admin/dashboard`
13. [Audit Log](#audit-log) — `/api/v1/admin/audit`
14. [Export](#export) — `/api/v1/admin/exports`
15. [Store Profile](#store-profile) — `/api/v1/admin/settings/store-profile`
16. [Remittance (COD Settlement)](#remittance-cod-settlement) — `/api/v1/admin/remittances`
17. [Health Check](#health-check) — `/api/v1/ping`

---

## Identity & Authentication
Base path: `/api/v1/auth`

Every endpoint below can additionally return `500 INTERNAL_ERROR` or `400 INVALID_REQUEST_BODY` per the global conventions above.

### `POST /api/v1/auth/register`
**Auth:** Public
**Summary:** Create a new customer account with a phone, an email, or both; returns issued tokens.

**Request body:**
```json
{
  "firstName": "string — required, max 100 chars",
  "lastName": "string — optional, max 100 chars",
  "phone": "string — optional, Egyptian mobile, normalized to E.164",
  "email": "string — optional, valid email format, max 255 chars",
  "password": "string — required, 8-72 chars",
  "locale": "string — optional, \"ar\" or \"en\", defaults to \"ar\""
}
```
At least one of `phone` or `email` is required — enforced in the service layer, not by Bean Validation.

Example:
```json
{
  "firstName": "محمد",
  "lastName": "أحمد",
  "phone": "01012345678",
  "email": "mohammed316@gmail.com",
  "password": "SecurePass123",
  "locale": "ar"
}
```

**Success response `201`:**
```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "refreshToken": "8f14e45fceea167a5a36dedd4bea2543a938c1f",
  "tokenType": "Bearer",
  "expiresIn": 1800,
  "user": {
    "id": 102,
    "firstName": "محمد",
    "lastName": "أحمد",
    "fullName": "محمد أحمد",
    "email": "mohammed316@gmail.com",
    "phone": "+201012345678",
    "emailVerified": false,
    "phoneVerified": false,
    "locale": "ar",
    "roles": ["CUSTOMER"]
  }
}
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `firstName`/`password` missing, `password` outside 8-72 chars, `email` malformed, or neither `phone` nor `email` supplied |
| 400 | INVALID_PHONE_FORMAT | `phone` supplied but is not a valid Egyptian mobile number |
| 409 | PHONE_ALREADY_EXISTS | Normalized phone already belongs to an account |
| 409 | EMAIL_ALREADY_EXISTS | Email (case-insensitive) already belongs to an account |

---

### `POST /api/v1/auth/login`
**Auth:** Public
**Summary:** Sign in with a mobile number or email in one `identifier` field.

**Request body:**
```json
{
  "identifier": "string — required, mobile number or email",
  "password": "string — required",
  "deviceInfo": "string — optional, shown in active sessions"
}
```

**Success response `200`:** same `AuthResponse` shape as `register`.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `identifier` or `password` missing/blank |
| 401 | INVALID_CREDENTIALS | No account matches the identifier, or the password does not match (same code either way, so the response cannot be used to enumerate accounts) |
| 403 | ACCOUNT_SUSPENDED | Credentials are correct but the account is inactive |

---

### `POST /api/v1/auth/refresh`
**Auth:** Public
**Summary:** Exchange a refresh token for a new access token; the presented refresh token is revoked and replaced (rotation).

**Request body:**
```json
{ "refreshToken": "string — required" }
```

**Success response `200`:** `AuthResponse` with a freshly issued access + refresh token pair.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `refreshToken` missing/blank |
| 401 | TOKEN_INVALID | No stored token matches the hash (unknown, malformed, or already-rotated token) |
| 401 | TOKEN_EXPIRED | Token found but expired, revoked, or already used |
| 403 | ACCOUNT_SUSPENDED | Token is valid but the owning account has since been suspended |

---

### `POST /api/v1/auth/logout`
**Auth:** Public
**Summary:** Sign out on this device by revoking the presented refresh token. Idempotent — an unknown token is silently ignored.

**Request body:**
```json
{ "refreshToken": "string — required" }
```

**Success response `200`:**
```json
{ "message": "Signed out" }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `refreshToken` missing/blank |

---

### `POST /api/v1/auth/logout-all`
**Auth:** Authenticated
**Summary:** Revoke every refresh token belonging to the caller, signing out all devices.

**Success response `200`:**
```json
{ "message": "Signed out on all devices" }
```

**Error responses:** only `401 UNAUTHORIZED` (global conventions).

---

### `POST /api/v1/auth/me`
**Auth:** Authenticated
**Summary:** Return the caller's identity as encoded in the current access token. Note: this is a `POST`, not a `GET`, and `firstName`/`lastName`/`fullName` are always `null` here since it's built from JWT claims, not a DB lookup.

**Success response `200`:**
```json
{
  "id": 102,
  "firstName": null,
  "lastName": null,
  "fullName": null,
  "email": "mohammed316@gmail.com",
  "phone": "+201012345678",
  "emailVerified": false,
  "phoneVerified": false,
  "locale": "ar",
  "roles": ["CUSTOMER"]
}
```

**Error responses:** only `401 UNAUTHORIZED` (global conventions).

---

### `POST /api/v1/auth/otp/send`
**Auth:** Public
**Summary:** Issue a one-time verification code by SMS or email for the given purpose. The code itself is never returned in the response.

**Request body:**
```json
{
  "destination": "string — required, mobile number or email",
  "purpose": "string — required, one of REGISTER | LOGIN | RESET | CHANGE_PHONE"
}
```

**Success response `200`:**
```json
{ "message": "A verification code has been sent" }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `destination` missing/blank, or `purpose` missing/invalid enum value |
| 400 | INVALID_PHONE_FORMAT | `destination` does not contain "@" and is not a valid Egyptian mobile number |
| 429 | OTP_TOO_MANY_ATTEMPTS | 5 or more codes already requested for this destination in the last hour |

---

### `POST /api/v1/auth/otp/verify`
**Auth:** Public
**Summary:** Verify a one-time code for the given destination and purpose. On success, marks the phone or email as verified on the matching user account, if one exists.

**Request body:**
```json
{
  "destination": "string — required, mobile number or email",
  "code": "string — required, exactly 6 digits",
  "purpose": "string — required, one of REGISTER | LOGIN | RESET | CHANGE_PHONE"
}
```

**Success response `200`:**
```json
{ "message": "Verified" }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `destination`/`code`/`purpose` missing, or `code` is not 6 digits |
| 400 | INVALID_PHONE_FORMAT | `destination` does not contain "@" and is not a valid Egyptian mobile number |
| 400 | OTP_INVALID | No outstanding unconsumed code for this destination/purpose, or the submitted code does not match |
| 400 | OTP_EXPIRED | The matching code exists but its 10-minute expiry has passed |
| 429 | OTP_TOO_MANY_ATTEMPTS | The matching code has exhausted its allowed verification attempts |

---

### `POST /api/v1/auth/password/forgot`
**Auth:** Public
**Summary:** Start a password reset. Always reports success, even for an unknown identifier, so the endpoint cannot be used to discover which accounts exist.

**Request body:**
```json
{ "identifier": "string — required, mobile number or email" }
```

**Success response `200`:**
```json
{ "message": "If the account exists, reset instructions have been sent" }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `identifier` missing/blank |

---

### `POST /api/v1/auth/password/reset`
**Auth:** Public
**Summary:** Complete a password reset using the token issued via `/password/forgot`. Revokes every existing session on success.

**Request body:**
```json
{
  "token": "string — required, raw reset token from the reset link",
  "newPassword": "string — required, 8-72 chars"
}
```

**Success response `200`:**
```json
{ "message": "Password updated. Please sign in again" }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `token` missing/blank, or `newPassword` missing/outside 8-72 chars |
| 401 | TOKEN_INVALID | No stored reset token matches the hash |
| 401 | TOKEN_EXPIRED | Token found but expired, already used, or superseded by a newer reset request |

---

## Catalog — Storefront
Base path: `/api/v1/products`, `/api/v1/categories`, `/api/v1/brands`, `/api/v1/variants`

All endpoints in this section are public (no auth). Response locale is resolved from the `Accept-Language` header (`ar` or `en`, default `ar`) — there is no locale query parameter.

### ProductController

#### `GET /api/v1/products`
**Summary:** Search and filter products. Every filter is optional and they compose (Specification pattern). Search text is Arabic-normalized (`ساعه ذهبى` matches `ساعة ذهبي`).

**Query params:**
| Name | Type | Meaning |
|---|---|---|
| `q` | string | Arabic-normalized full-text search |
| `categoryId` | long | Restrict to one category |
| `brandIds` | long[] | Include products of any of these brands |
| `minPrice` / `maxPrice` | decimal | Tax-inclusive price range |
| `attributeValueIds` | long[] | Match any of these attribute values (e.g. colour=gold OR silver) |
| `inStockOnly` | boolean | Only products with available stock |
| `featured` | boolean | Only featured products |
| `newArrival` | boolean | Only new-arrival products |
| `fulfillmentType` | enum | `READY_MADE` \| `MADE_TO_ORDER` \| `CUSTOM_WORK` — how the product is sold. Omit for all types. An unknown value returns `400 VALIDATION_FAILED` |
| `sort` | string | `newest` (default), `price_asc`, `price_desc`, `name` |
| `page` / `size` | int | Pagination; `size` default 24, capped at 60 |

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 101,
      "slug": "classic-gold-watch",
      "name": "الساعة الكلاسيكية الذهبية",
      "shortDescription": "ساعة سويسرية الصنع بسوار ذهبي",
      "brandName": "Velora Timepieces",
      "categorySlug": "watches",
      "imageUrl": "https://cdn.velora.com/products/101/main.jpg",
      "imageAlt": "Classic Gold Watch",
      "hoverImageUrl": "https://cdn.velora.com/products/101/angle.jpg",
      "minPrice": "4599.0000",
      "maxPrice": "5299.0000",
      "compareAtPrice": "5999.0000",
      "discountPercent": 12,
      "inStock": true,
      "availableQty": 7,
      "featured": true,
      "newArrival": false,
      "fulfillmentType": "READY_MADE",
      "shippingSizeClass": "MEDIUM",
      "requiresAssembly": true,
      "assemblyFee": 300.0000
    }
  ],
  "page": 0, "size": 24, "totalElements": 137, "totalPages": 6,
  "first": true, "last": false, "empty": false
}
```

**Error responses:** `400 VALIDATION_FAILED` when a filter param cannot be bound — an unknown `fulfillmentType` (e.g. `BANANA`) or a non-numeric `categoryId`. `ProductFilterRequest` is bound as a whole object, so Spring reports a bad field as a binding failure, which the global handler maps to `VALIDATION_FAILED` with an `errors` array naming the field. It is not `INVALID_PARAMETER` and never a `500`.

---

#### `GET /api/v1/products/{slug}`
**Summary:** Product detail by slug. Returns the full variant matrix (all colours/sizes, prices, stock, images) in one call.

**Success response `200`:**
```json
{
  "id": 101,
  "slug": "classic-gold-watch",
  "name": "الساعة الكلاسيكية الذهبية",
  "shortDescription": "ساعة سويسرية الصنع بسوار ذهبي",
  "description": "حركة سويسرية أوتوماتيكية، مقاومة للماء حتى 50 متر.",
  "brand": { "id": 5, "slug": "velora-timepieces", "name": "Velora Timepieces", "logoUrl": "https://cdn.velora.com/brands/5/logo.png" },
  "categoryPath": [
    { "id": 1, "slug": "watches", "name": "ساعات" },
    { "id": 4, "slug": "mens-watches", "name": "ساعات رجالية" }
  ],
  "priceRange": { "min": "4599.0000", "max": "5299.0000" },
  "variantOptions": [
    {
      "attributeId": 10, "code": "color", "name": "اللون",
      "values": [
        { "id": 201, "code": "gold", "name": "ذهبي", "hexColor": "#C9A227", "productCount": null },
        { "id": 202, "code": "silver", "name": "فضي", "hexColor": "#C0C0C0", "productCount": null }
      ]
    }
  ],
  "variants": [
    {
      "id": 5001, "sku": "WCH-CGW-GLD-42", "summary": "ذهبي / 42 مم",
      "price": "4599.0000", "compareAtPrice": "5199.0000", "discountPercent": 12,
      "attributeValueIds": [201, 301], "availableQty": 7, "inStock": true,
      "images": [{ "id": 9001, "url": "https://cdn.velora.com/variants/5001/1.jpg", "thumbUrl": "https://cdn.velora.com/variants/5001/1_thumb.jpg", "alt": "Classic Gold Watch - gold", "main": true }]
    }
  ],
  "specifications": [{ "code": "movement", "name": "الحركة", "value": "أوتوماتيكي سويسري" }],
  "images": [{ "id": 9000, "url": "https://cdn.velora.com/products/101/main.jpg", "thumbUrl": "https://cdn.velora.com/products/101/main_thumb.jpg", "alt": "Classic Gold Watch", "main": true }],
  "inStock": true, "featured": true, "newArrival": false,
  "fulfillmentType": "READY_MADE", "shippingSizeClass": "MEDIUM",
  "requiresAssembly": true, "assemblyFee": 300.0000,
  "seo": { "metaTitle": "الساعة الكلاسيكية الذهبية | Velora", "metaDescription": "تسوق الساعة الكلاسيكية الذهبية.", "canonicalPath": "/products/classic-gold-watch" }
}
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 404 | PRODUCT_NOT_FOUND | No product with this slug, archived, or not `ACTIVE` — a draft looks identical to nonexistent |

---

#### `GET /api/v1/products/{id}/related`
**Summary:** Related products — same category, excludes the product itself. Fixed internal limit of 8, not paginated.

**Success response `200`:** array of `ProductSummaryResponse` (same shape as the search results' `content` items).

**Error responses:** `404 PRODUCT_NOT_FOUND` — no non-archived product with this id (does not require `ACTIVE` status, unlike `GET /{slug}`).

---

#### `GET /api/v1/products/featured`
**Summary:** Featured products for homepage merchandising (`featured=true`, sorted `newest`).

**Query params:** `page`, `size` (default 12, capped 60).

**Success response `200`:** same envelope as `GET /api/v1/products`.

---

#### `GET /api/v1/products/new-arrivals`
**Summary:** New arrivals (`newArrival=true`, sorted `newest`).

**Query params:** `page`, `size` (default 12, capped 60).

**Success response `200`:** same envelope as `GET /api/v1/products`.

---

#### `GET /api/v1/products/best-sellers`
**Auth:** Public
**Summary:** Best sellers for the homepage strip. Same `ProductSummaryResponse` items, envelope, `Accept-Language` handling and paging as `new-arrivals`.

**Query params:** `page` (default 0), `size` (default 12, capped 60).

**Ranking.** Units sold = sum over order lines of `quantity - quantityReturned` (returned units are netted out). A line counts unless its order's fulfilment status is `CANCELLED`, `RETURNED`, `RETURNED_TO_SELLER` or `REFUSED_ON_DELIVERY`; every other status counts, including `PENDING` and `PARTIALLY_RETURNED`. Only `ACTIVE`, non-archived products appear (a product unpublished or archived after selling drops out). Order: units sold descending, ties newest product first. One aggregate query; no per-product queries.

**Fill.** Products with sales come first. If fewer products than `size` have sales, the page is topped up (and later pages continue) with the remaining visible products, **featured first, then newest** — so the strip is never empty, even on a store with no orders yet. `totalElements` is therefore the number of all visible products, not only those with sales; the response does not mark which items were genuinely ranked.

**Success response `200`:** same envelope as `GET /api/v1/products` (`content`, `page`, `size`, `totalElements`, `totalPages`, `first`, `last`, `empty`).

There is no `sort=best_selling` on `GET /api/v1/products`.

---

### VariantController

#### `GET /api/v1/variants/{id}/availability`
**Summary:** Live availability for a single variant — call when the customer changes colour/size, and again right before add-to-cart, since the product page's figures can be a few seconds stale.

**Path params:** `id` — variant id (never the product id).

**Success response `200`:**
```json
{
  "variantId": 5001,
  "sku": "WCH-CGW-GLD-42",
  "price": "4599.0000",
  "availableQty": 7,
  "inStock": true,
  "sellable": true
}
```
`availableQty = qty_on_hand - qty_reserved`; `inStock = availableQty > 0`; `sellable` = variant is `ACTIVE`, not archived, and in stock — gate add-to-cart on `sellable`, not `inStock` alone.

**Error responses:** `404 VARIANT_NOT_FOUND`.

---

### SearchController

#### `GET /api/v1/search/suggestions`
**Auth:** Public — no token.
**Summary:** Type-ahead for the search box: up to 6 products and 4 categories matching what has been typed so far.

**Query params:** `q` (optional string; at most 60 characters are used).

**Success response `200`** — real bodies, verbatim from the wire (test data; the second product has no image):
```json
{"products":[{"name":"كرسي حديد مشغول 395d71","slug":"wire-3277e8a5","price":980.0000},{"name":"كرسي خشب زان 395d71","slug":"wire-6cf00c4b","imageUrl":"http://localhost:8080/uploads/products/2026/10/chair.png","price":1450.0000}],"categories":[]}
```
and, for a query that matches a category:
```json
{"products":[],"categories":[{"id":6359,"name":"كراسي 395d71","slug":"wire-395d71-0"}]}
```
- **Both lists are always present**, empty when nothing matches. A missing or blank `q`, one that is shorter than 2 letters after Arabic folding, or only punctuation, is `200` with two empty lists — **never an error, and never `404`**.
- `ProductSuggestion`: `name` (language of `Accept-Language`, `ar` default), `slug`, `imageUrl` (absent when the product has none), `price` (the lowest price among its active variants — a "from" price, tax-inclusive; absent when no variant is on sale). Nothing else.
- `CategorySuggestion`: `id` (the same id `GET /api/v1/categories/tree` returns for that category, so a client that addresses categories by id needs no lookup), `name`, `slug` (what goes in the URL, so each row can be a real link). Products carry no `id`: their slug builds the link.
- **Products** match exactly as `GET /api/v1/products?q=` does: `ACTIVE` and not archived; the normalized name and short description, in **either** language, or the slug. Newest first. A suggestion therefore never disagrees with the results page.
- **Categories** are `PRODUCT`-scope, active, and reachable from the shop menu (no inactive ancestor), in menu order. A `PORTFOLIO` category never appears. An empty category does (like the menu).
- **Arabic spelling is folded on the server** by `ArabicNormalizer` (alef forms, ة/ه, ى/ي, tashkeel, tatweel): `اثاث` finds `أثاث`, `كرسى` finds `كرسي`, `طاوله` finds `طاولة`, `سرير` finds `سريــر`. Several words match in order.
- Out of scope: typo tolerance, synonyms, analytics. The match is a substring after folding.
- Called per keystroke — debounce (~250 ms) and drop stale responses. Cost note: the product match scans `search_text`; see `ROYAL_BUSINESS_RULES.md` §2.10 for the catalogue sizes where that stops being cheap.

**Error responses:** none beyond the global conventions.

---

### BrandController

#### `GET /api/v1/brands`
**Summary:** List active brands, Arabic name ascending. Not paginated.

**Success response `200`:**
```json
[
  { "id": 5, "slug": "velora-timepieces", "name": "Velora Timepieces", "logoUrl": "https://cdn.velora.com/brands/5/logo.png" },
  { "id": 8, "slug": "nour-perfumes", "name": "نور للعطور", "logoUrl": "https://cdn.velora.com/brands/8/logo.png" }
]
```

---

### CategoryController

#### `GET /api/v1/categories/tree`
**Summary:** Full category tree for the header mega-menu, built recursively from one flat query (max depth guard: 5 levels).

**Only `PRODUCT` categories.** A category has a `scope` (`PRODUCT` or `PORTFOLIO`); a `PORTFOLIO` category (doors, windows, stairs — the portfolio's own) never appears here, in `GET /categories/{slug}`, or in any product filter. The tree is **not** filtered by product count: an empty `PRODUCT` category stays listed on purpose (the client wants to see the whole structure before filling it) — only `active` and `scope` decide visibility.

`imageUrl`/`bannerUrl` are built at read time from the uploaded image's storage key (see `POST /admin/categories/{id}/images` below) — `null` when no image of that type has been uploaded yet.

**Success response `200`:**
```json
[
  {
    "id": 1, "slug": "watches", "name": "ساعات",
    "imageUrl": "http://localhost:8080/uploads/categories/2026/09/3f2a1b9c8e7d4a5b.jpg", "bannerUrl": "http://localhost:8080/uploads/categories/2026/09/9e1d4a5b3f2a1b9c.jpg",
    "displayOrder": 1,
    "children": [
      { "id": 4, "slug": "mens-watches", "name": "ساعات رجالية", "imageUrl": "http://localhost:8080/uploads/categories/2026/09/a5b3f2a1b9c8e7d4.jpg", "bannerUrl": null, "displayOrder": 1, "children": [] }
    ]
  }
]
```

---

#### `GET /api/v1/categories/{slug}`
**Summary:** Category landing page: name/description, banner, children, breadcrumb.

**Success response `200`:**
```json
{
  "id": 1, "slug": "watches", "name": "ساعات",
  "description": "تشكيلة واسعة من الساعات الفاخرة.",
  "imageUrl": "http://localhost:8080/uploads/categories/2026/09/3f2a1b9c8e7d4a5b.jpg", "bannerUrl": "http://localhost:8080/uploads/categories/2026/09/9e1d4a5b3f2a1b9c.jpg",
  "children": [ { "id": 4, "slug": "mens-watches", "name": "ساعات رجالية", "imageUrl": "http://localhost:8080/uploads/categories/2026/09/a5b3f2a1b9c8e7d4.jpg", "bannerUrl": null, "displayOrder": 1, "children": [] } ],
  "breadcrumb": [ { "id": 1, "slug": "watches", "name": "ساعات" } ],
  "metaTitle": "ساعات فاخرة | Velora",
  "metaDescription": "تسوق أحدث تشكيلة من الساعات الفاخرة."
}
```

**Error responses:** `404 RESOURCE_NOT_FOUND` — note the service uses the generic code here, not the more specific `CATEGORY_NOT_FOUND` that exists in the catalog. The same `404` answers the slug of a `PORTFOLIO` category: it is not a shop category, so it is indistinguishable from an unknown slug.

---

#### `GET /api/v1/categories/filters`
**Summary:** Filter facets (brands + filterable attribute values) for the sidebar, optionally scoped by `categoryId`. Only attribute facets are actually scoped — the brand list is always global. `minPrice`/`maxPrice` in the response are currently always `null` (not yet implemented server-side).

**Query params:** `categoryId` (optional).

**Success response `200`:**
```json
{
  "brands": [ { "id": 5, "slug": "velora-timepieces", "name": "Velora Timepieces", "logoUrl": "https://cdn.velora.com/brands/5/logo.png" } ],
  "attributes": [
    {
      "attributeId": 10, "code": "color", "name": "اللون",
      "values": [
        { "id": 201, "code": "gold", "name": "ذهبي", "hexColor": "#C9A227", "productCount": 34 },
        { "id": 202, "code": "silver", "name": "فضي", "hexColor": "#C0C0C0", "productCount": 21 }
      ]
    }
  ],
  "minPrice": null, "maxPrice": null
}
```

---

## Catalog — Admin
Base path: `/api/v1/admin/products`, `/api/v1/admin/variants`, `/api/v1/admin/categories`, `/api/v1/admin/brands`, `/api/v1/admin/attributes`

**Auth:** Admin only, on every endpoint below. A unique-constraint race caught at the DB level (two admins saving the same slug/SKU/code at once) surfaces as `409 SLUG_ALREADY_EXISTS` / `409 SKU_ALREADY_EXISTS` / `409 BARCODE_ALREADY_EXISTS` / `409 ATTRIBUTE_CODE_EXISTS` / `409 ATTRIBUTE_VALUE_CODE_EXISTS`, or a generic `409 DUPLICATE_VALUE` / `409 REFERENCED_BY_OTHER_RECORDS` — not repeated per endpoint.

### AdminProductController — `/api/v1/admin/products`

#### `GET /api/v1/admin/products`
**Summary:** List all products, including drafts and archived, paginated.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 501, "slug": "classic-gold-watch", "status": "ACTIVE",
      "nameAr": "ساعة كلاسيك ذهبية", "nameEn": "Classic Gold Watch",
      "categoryId": 12, "categoryName": "ساعات رجالية", "brandId": 3, "brandName": "فيلورا",
      "featured": false, "newArrival": true,
      "fulfillmentType": "READY_MADE", "shippingSizeClass": "MEDIUM",
      "requiresAssembly": true, "assemblyFee": 300.0000,
      "variantCount": 2, "imageCount": 4,
      "minPrice": 2200.00, "maxPrice": 2600.00, "availableQty": 56,
      "publishedAt": "2026-07-01T09:00:00Z", "archivedAt": null,
      "createdAt": "2026-06-28T14:22:10Z", "updatedAt": "2026-08-10T11:05:44Z",
      "warnings": []
    }
  ],
  "page": 0, "size": 20, "totalElements": 137, "totalPages": 7, "first": true, "last": false, "empty": false
}
```

---

#### `GET /api/v1/admin/products/{id}`
**Summary:** Get one product (any status).

**Success response `200`:** single `ProductAdminResponse` object (shape above).

**Error responses:** `404 PRODUCT_NOT_FOUND`.

---

#### `POST /api/v1/admin/products`
**Summary:** Create a product as `DRAFT`. Slug and Arabic `search_text` are server-generated; variants are added separately.

**Request body:**
```json
{
  "categoryId": 12,
  "brandId": 3,
  "slug": null,
  "translations": [
    { "locale": "ar", "name": "ساعة كلاسيك ذهبية", "shortDescription": "ساعة أنيقة", "description": null, "metaTitle": null, "metaDescription": null },
    { "locale": "en", "name": "Classic Gold Watch", "shortDescription": "An elegant timepiece", "description": null, "metaTitle": null, "metaDescription": null }
  ],
  "featured": false,
  "newArrival": true,
  "specifications": [ { "attributeId": 9, "attributeValueId": null, "valueText": "Automatic" } ],
  "fulfillmentType": "READY_MADE",
  "shippingSizeClass": "MEDIUM",
  "requiresAssembly": true,
  "assemblyFee": 300
}
```
`categoryId` required. `translations` required, non-empty, each `locale` one of `ar`|`en`, `name` required (max 255).

`fulfillmentType` — `READY_MADE` \| `MADE_TO_ORDER` \| `CUSTOM_WORK`; how the product is sold, **not** what it is (watch / wallet / perfume is the category). Optional on create, defaults to `READY_MADE`. Only `READY_MADE` products can be added to a cart.
`shippingSizeClass` — `SMALL` \| `MEDIUM` \| `LARGE`. **Required when `fulfillmentType` is `READY_MADE`** (including when it is omitted and defaulted); optional for the other two types. Missing → `400 VALIDATION_FAILED`.
`requiresAssembly` — boolean, optional, defaults to `false`: the piece has to be assembled on delivery.
`assemblyFee` — decimal `>= 0`, optional, defaults to `0`: the fee **per piece**, **tax-inclusive** like every price. It is only charged while `requiresAssembly` is `true`; a stored fee on a product with `requiresAssembly: false` is ignored at the cart, quote and checkout. A negative value fails `400 VALIDATION_FAILED`. Fees are `0` for now — nothing is charged until a fee is set.

**Success response `201`:** `ProductAdminResponse`, `status: "DRAFT"`, `variantCount: 0`, `warnings` including `"No variants — this product cannot be published or bought"` and `"No images"`.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | Missing/invalid fields, or no `slug` derivable (non-Latin names only, no `slug` override) |
| 404 | CATEGORY_NOT_FOUND | `categoryId` does not exist |
| 400 | CATEGORY_SCOPE_MISMATCH | `categoryId` is a `PORTFOLIO` category — a product goes in a `PRODUCT` one (same on update) |
| 404 | BRAND_NOT_FOUND | `brandId` given but does not exist |

---

#### `PUT /api/v1/admin/products/{id}`
**Summary:** Update category, brand, slug, translations and specifications. `translations`/`specifications`, if present, fully replace the existing set.

**Request body:** same shape as create (minus `slug` required — only changes if different).

`requiresAssembly` and `assemblyFee` follow the same rule — **omit or send `null` to leave unchanged**; to switch assembly off send `requiresAssembly: false` (and `assemblyFee: 0` to clear the fee).

`fulfillmentType` and `shippingSizeClass`: **omit or send `null` to leave the stored value unchanged** (there is no way to clear a value with `null`). After applying them, a `READY_MADE` product must have a `shippingSizeClass` or the request fails with `400 VALIDATION_FAILED`. Products that existed before this field was added are `READY_MADE` with `shippingSizeClass: null`, so the first edit of each must supply a size.

**Success response `200`:** `ProductAdminResponse`.

**Error responses:** `404 PRODUCT_NOT_FOUND`, `404 CATEGORY_NOT_FOUND`, `400 CATEGORY_SCOPE_MISMATCH` (`categoryId` is a `PORTFOLIO` category), `404 BRAND_NOT_FOUND`, `400 VALIDATION_FAILED`.

---

#### `PATCH /api/v1/admin/products/{id}/publish`
**Summary:** Move a product to `ACTIVE`. Always requires an Arabic name. A `READY_MADE` product also needs at least one variant; `MADE_TO_ORDER` and `CUSTOM_WORK` products publish without variants.

**Success response `200`:** `ProductAdminResponse`, `status: "ACTIVE"`, `publishedAt` set.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 404 | PRODUCT_NOT_FOUND | No product with this id |
| 409 | PRODUCT_HAS_NO_VARIANTS | `READY_MADE` product has zero variants (never raised for the other fulfillment types) |
| 409 | PRODUCT_MISSING_ARABIC_NAME | No `ar` translation on the product |

---

#### `POST /api/v1/admin/products/bulk-status`
**Summary:** Publish or unpublish many products at once (the product list's checkboxes and "Publish all drafts"). Body `{"action": "PUBLISH" | "UNPUBLISH", "ids": [..]}`, at most 500 ids. `PUBLISH` takes DRAFT products live, `UNPUBLISH` returns ACTIVE ones to draft. Each product is its own transaction, so one that cannot go live does not hold back the rest. Archived products are never touched.

**Success response `200`:** `ProductBulkStatusResponse` — `action`, `requested` (distinct ids), `succeeded` (ids that changed) and `skipped` (`[{id, name, reason}]`). `reason`: `NOT_DRAFT` · `NOT_ACTIVE` · `PRODUCT_NOT_FOUND` · `PRODUCT_HAS_NO_VARIANTS` · `PRODUCT_MISSING_ARABIC_NAME`.

**Error responses:** `400 VALIDATION_FAILED` (no ids, more than 500, or no action).

---

### `PATCH /api/v1/admin/products/{id}/unpublish`
**Summary:** Move a product back to `DRAFT`.

**Success response `200`:** `ProductAdminResponse`, `status: "DRAFT"`.

**Error responses:** `404 PRODUCT_NOT_FOUND`.

---

#### `PATCH /api/v1/admin/products/{id}/archive`
**Summary:** Soft delete. Order lines keep referencing this product; the row is never removed.

**Success response `200`:** `ProductAdminResponse`, `status: "ARCHIVED"`, `archivedAt` set.

**Error responses:** `404 PRODUCT_NOT_FOUND`.

---

#### `POST /api/v1/admin/products/{id}/duplicate`
**Summary:** Copy a product's content (translations, category, brand, `fulfillmentType`, `shippingSizeClass`) as a new `DRAFT`. SKUs, stock and images are not copied.

**Success response `201`:** `ProductAdminResponse` for the new product (name suffixed `" (copy)"`, fresh unique slug).

**Error responses:** `404 PRODUCT_NOT_FOUND` (source).

---

#### `GET /api/v1/admin/products/{id}/images`
**Summary:** List a product's images (max 20, not paginated).

**Success response `200`:**
```json
[
  {
    "id": 901, "key": "products/2026/08/3f2a1b9c8e7d4a5b.jpg",
    "url": "http://localhost:8080/uploads/products/2026/08/3f2a1b9c8e7d4a5b.jpg", "thumbUrl": null,
    "altTextAr": "ساعة كلاسيك ذهبية - منظر أمامي", "altTextEn": "Classic Gold Watch - front view",
    "main": true, "displayOrder": 0, "variantId": null
  }
]
```

**Error responses:** `404 PRODUCT_NOT_FOUND`.

---

#### `POST /api/v1/admin/products/{id}/images`
**Summary:** Upload a product image. `multipart/form-data`: part `file` (JPEG/PNG/WebP/AVIF, up to 5 MB) and optional query param `variantId`. The first image uploaded becomes `main` automatically. **The file's real bytes must be an image of an allowed type** — a file that only claims to be one (HTML renamed `.png`, a GIF, a PDF) is refused with `400 VALIDATION_FAILED`; the stored extension comes from the detected type, never from the filename.

**Path/Query params:** `id` (path), `file` (multipart part, required), `variantId` (query, optional).

**Success response `201`:** `ImageResponse` (shape above).

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | File missing/empty, over 5 MB (app-level check), unsupported content type, or product already has 20 images |
| 404 | PRODUCT_NOT_FOUND | No product with this id |
| 404 | VARIANT_NOT_FOUND | `variantId` given but does not exist |
| 413 | FILE_TOO_LARGE | Multipart request exceeds the server's configured upload limit |

---

#### `PUT /api/v1/admin/products/{id}/images/{imageId}`
**Summary:** Update image metadata — alt text, display order, main flag, or reattach to a different variant. Setting `main: true` unsets it on every other image of the product.

**Request body:**
```json
{ "variantId": 777, "altTextAr": "منظر جانبي", "altTextEn": "Side view", "main": false, "displayOrder": 1 }
```
All fields optional/nullable — only supplied fields are applied.

**Success response `200`:** updated `ImageResponse`.

**Error responses:** `404 PRODUCT_NOT_FOUND`, `404 RESOURCE_NOT_FOUND` (image doesn't belong to this product), `404 VARIANT_NOT_FOUND`.

---

#### `DELETE /api/v1/admin/products/{id}/images/{imageId}`
**Summary:** Delete an image. If it was the main image, the next remaining image is promoted to main.

**Success response `204`:** no body.

**Error responses:** `404 PRODUCT_NOT_FOUND`, `404 RESOURCE_NOT_FOUND`.

---

### AdminVariantController — `/api/v1/admin`

#### `GET /api/v1/admin/products/{productId}/variants`
**Summary:** List a product's non-archived variants, ordered by position. Plain array, not paginated.

**Success response `200`:**
```json
[
  {
    "id": 2001, "productId": 501, "sku": "VLR-CLASSIC-GLD-42", "barcode": "6221234567890",
    "summary": "ذهبي / 42 مم", "price": 2400.00, "compareAtPrice": 2800.00, "costPrice": 1500.00,
    "taxRate": 0.1400, "weightGrams": 120, "status": "ACTIVE", "attributeValueIds": [15, 22],
    "qtyOnHand": 30, "qtyReserved": 4, "qtyAvailable": 26, "minStockLevel": 3, "lowStock": false
  }
]
```
An unknown `productId` returns an empty array rather than a 404.

---

#### `POST /api/v1/admin/products/{productId}/variants/preview`
**Summary:** Generate every combination of the selected attribute values, without saving. Review and prune, then `POST` the survivors to `/variants`.

**Request body:**
```json
{ "selections": [ { "attributeId": 8, "valueIds": [15, 16] }, { "attributeId": 9, "valueIds": [22, 23, 24] } ] }
```

**Success response `200`:**
```json
{
  "totalCombinations": 6, "existingCount": 1,
  "combinations": [ { "suggestedSku": "VLR-CLASSIC-GLD-42", "summary": "ذهبي / 42 مم", "attributeValueIds": [15, 22], "valueNames": ["Gold", "42mm"], "alreadyExists": false } ],
  "warnings": ["1 combination(s) already exist and will be skipped on save."]
}
```
Two independent warnings can appear: `"The selection produces %d combinations. Showing the first 200 — select fewer values, or add the rest individually."` when the full cartesian product exceeds 200, and `"%d combination(s) already exist and will be skipped on save."` when any generated combination matches an existing variant.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | A selection's `valueIds` don't belong to the referenced attribute |
| 404 | PRODUCT_NOT_FOUND | No product with this id |
| 404 | ATTRIBUTE_NOT_FOUND | `attributeId` does not exist |
| 400 | ATTRIBUTE_NOT_VARIANT_DEFINING | Attribute is informational (`variantDefining: false`) and cannot generate variants |

---

#### `POST /api/v1/admin/products/{productId}/variants`
**Summary:** Create and/or update variants in one call. `id: null` creates, `id` set updates. Combinations already present among create-items are silently skipped. Every created variant gets an inventory row (opening stock writes a `PURCHASE_RECEIVED` stock movement); a price change on update is audit-logged.

**Request body:**
```json
{
  "variants": [
    {
      "id": null, "sku": "VLR-CLASSIC-GLD-42", "barcode": "6221234567890",
      "price": 2400.00, "compareAtPrice": 2800.00, "costPrice": 1500.00, "taxRate": 0.1400,
      "weightGrams": 120, "attributeValueIds": [15, 22], "initialStock": 30, "minStockLevel": 3
    }
  ]
}
```
`price` required, `>= 0`. `weightGrams`/`initialStock`/`minStockLevel`: `>= 0` if present. `taxRate` defaults to `0.1400` on create. `sku` required on create; unique (case-insensitive, upper-cased on save).

**Success response `200`:** array of `VariantAdminResponse` — only variants actually created/updated (skipped duplicates omitted).

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `sku` missing/blank on a create item |
| 404 | PRODUCT_NOT_FOUND | No product with this id |
| 404 | VARIANT_NOT_FOUND | `id` set on an item but does not exist |
| 404 | ATTRIBUTE_VALUE_NOT_FOUND | An id in `attributeValueIds` does not exist |
| 409 | SKU_ALREADY_EXISTS | `sku` already used by another variant |
| 409 | BARCODE_ALREADY_EXISTS | `barcode` already used by another variant |

---

#### `DELETE /api/v1/admin/variants/{variantId}`
**Summary:** Archive a variant (soft delete — SKU never reused).

**Success response `204`:** no body.

**Error responses:** `404 VARIANT_NOT_FOUND`.

---

### AdminTaxonomyController — `/api/v1/admin` (categories, brands, attributes)

#### `GET /api/v1/admin/categories`
**Summary:** Full category tree, including inactive categories — same shape as the storefront `GET /api/v1/categories/tree`, but staff need to see what was turned off in order to turn it back on. Response language follows `Accept-Language` (`ar` default), same as the storefront tree.

**Query params:** `scope` (optional) — `PRODUCT` or `PORTFOLIO`. Omit it for both; every node carries its own `scope`. The product form asks for `PRODUCT`, the portfolio form for `PORTFOLIO`. Anything else is `400 INVALID_PARAMETER`.

**Success response `200`:**
```json
[
  {
    "id": 1, "slug": "watches", "scope": "PRODUCT",
    "translations": [ { "locale": "ar", "name": "ساعات", "description": null, "metaTitle": null, "metaDescription": null } ],
    "imageUrl": "http://localhost:8080/uploads/categories/2026/09/3f2a1b9c8e7d4a5b.jpg", "bannerUrl": "http://localhost:8080/uploads/categories/2026/09/9e1d4a5b3f2a1b9c.jpg",
    "displayOrder": 1, "active": true, "productCount": 42,
    "children": [
      { "id": 4, "slug": "discontinued-line", "scope": "PRODUCT", "translations": [ { "locale": "ar", "name": "خط موقوف", "description": null, "metaTitle": null, "metaDescription": null } ], "imageUrl": null, "bannerUrl": null, "displayOrder": 1, "active": false, "productCount": 0, "children": [] }
    ]
  }
]
```
Unlike the storefront tree, every node carries `active` and the full `translations[]`, since `PUT /api/v1/admin/categories/{id}` replaces them wholesale.

**Error responses:** none beyond the global conventions.

---

#### `POST /api/v1/admin/categories`
**Summary:** Create a category. Slug is auto-generated (de-duplicated with a numeric suffix) from `slug` or the first translation's name. Images are not set here — upload them afterwards with `POST /api/v1/admin/categories/{id}/images`.

**Request body:**
```json
{
  "parentId": null, "slug": "mens-watches",
  "translations": [
    { "locale": "ar", "name": "ساعات رجالية", "shortDescription": null, "description": null, "metaTitle": null, "metaDescription": null },
    { "locale": "en", "name": "Men's Watches", "shortDescription": null, "description": null, "metaTitle": null, "metaDescription": null }
  ],
  "displayOrder": 1, "active": true,
  "scope": "PRODUCT"
}
```
`scope` is optional: `PRODUCT` or `PORTFOLIO`. Omitted on create it is `PRODUCT` — or the parent's scope when a `parentId` is given, since a child cannot have any other. A `PORTFOLIO` category is for the portfolio only (see `GET /api/v1/portfolio/categories`): it never appears in the shop navigation.

**Success response `201`:**
```json
{ "id": 12 }
```

**Error responses:** `404 CATEGORY_NOT_FOUND` (`parentId` doesn't exist), `400 CATEGORY_SCOPE_MISMATCH` (`scope` differs from the parent's — a child always shares its parent's scope), `409 SLUG_ALREADY_EXISTS` (rare dedup race).

**Slugs are unique across both scopes.** A portfolio "أبواب" next to a shop "أبواب" takes `-2`. That is deliberate and cosmetic: scoping the slug would make `findBySlug` ambiguous.

---

#### `PUT /api/v1/admin/categories/{id}`
**Summary:** Update a category — re-parent, rename, re-slug, toggle active.

**Request body:** same shape as create.

> ### ⚠ `scope` is the ONE field that is NOT replaced wholesale
> Everything else on this `PUT` is full-replace: an omitted `parentId` moves the category to the root, omitted translations are deleted, and so on. **`scope` is the exception: omitted (or `null`) means "no change".**
>
> **Why:** if an omitted `scope` meant "reset to `PRODUCT`", any client that does not send it yet — an older form, a script — would silently turn a `PORTFOLIO` category into a product category. It would then appear in the shop navigation and nobody would notice until a customer clicked an empty category. Treated as "no change", a client that forgets the field changes nothing at all. Fail safe beats fail silent.
>
> Do not assume `scope` behaves like the other fields, and do not "fix" it to match them. To change a category's scope send the new value explicitly — allowed only while the category has no children, no products and no portfolio items (`409 CATEGORY_SCOPE_IN_USE`).

**Success response `200`:**
```json
{ "id": 12 }
```

**Error responses:** `404 CATEGORY_NOT_FOUND`, `400 CATEGORY_CYCLE` (`parentId` equals own id), `400 CATEGORY_SCOPE_MISMATCH` (the new `parentId` has a different scope than the category), `409 CATEGORY_SCOPE_IN_USE` (`scope` changed on a category that has children, products or portfolio items — archived ones count), `409 SLUG_ALREADY_EXISTS`.

> `409 CATEGORY_NOT_EMPTY` exists in the error catalog for blocking removal of a non-empty category, but no delete endpoint is exposed here — categories are only created/updated.

---

#### `POST /api/v1/admin/categories/{id}/images`
**Summary:** Upload (or replace) the `CARD` or `BANNER` image for a category. Each type holds exactly one image — uploading again with the same `imageType` deletes the old file and replaces it, it does not add a second image. Multipart, JPEG/PNG/WebP/AVIF up to 5 MB, same limits as product images. The same real-bytes check applies.

**Request:** `multipart/form-data`
- `file` — the image
- `imageType` (query param) — `CARD` or `BANNER`

```
POST /api/v1/admin/categories/12/images?imageType=CARD
Content-Type: multipart/form-data; boundary=...
```

**Success response `200`:** the full updated category (same shape as one node of `GET /api/v1/admin/categories`), so the admin UI can show the new image immediately without a second call.
```json
{
  "id": 12, "slug": "mens-watches",
  "translations": [ "..." ],
  "imageUrl": "http://localhost:8080/uploads/categories/2026/09/a5b3f2a1b9c8e7d4.jpg", "bannerUrl": null,
  "displayOrder": 1, "active": true, "productCount": 0, "children": []
}
```

**Error responses:** `404 CATEGORY_NOT_FOUND`, `400 VALIDATION_FAILED` (file too large, empty, or not an accepted image type), `400 INVALID_PARAMETER` (`imageType` is neither `CARD` nor `BANNER`).

---

#### `DELETE /api/v1/admin/categories/{id}/images/{imageType}`
**Summary:** Removes the `CARD` or `BANNER` image — the column reverts to `null` (so the storefront hides the element instead of showing a broken image) and the stored file is deleted.

**Success response:** `204 No Content`.

**Error responses:** `404 CATEGORY_NOT_FOUND`, `400 INVALID_PARAMETER` (`imageType` is neither `CARD` nor `BANNER`).

> Out of scope by design: the storefront's "New Arrivals" promo image is a marketing banner, not a category attribute — it changes with campaigns and stays in the front end's `assets` folder until a dedicated promotional-banner system exists.

---

#### `GET /api/v1/admin/brands`
**Summary:** All brands, including inactive ones — same shape as the storefront `GET /api/v1/brands`. Response language follows `Accept-Language` (`ar` default).

**Success response `200`:**
```json
[
  { "id": 5, "slug": "velora-timepieces", "name": "Velora Timepieces", "logoUrl": "https://cdn.velora.com/brands/5/logo.png" },
  { "id": 9, "slug": "retired-brand", "name": "علامة موقوفة", "logoUrl": null }
]
```

**Error responses:** none beyond the global conventions.

---

#### `POST /api/v1/admin/brands`
**Summary:** Create a brand.

**Request body:**
```json
{ "slug": "velora", "nameAr": "فيلورا", "nameEn": "Velora", "logoUrl": "https://cdn.velora.com/brands/velora.png", "active": true }
```
`nameAr`/`nameEn` required (max 150 each).

**Success response `201`:**
```json
{ "id": 3 }
```

**Error responses:** `400 VALIDATION_FAILED` (no slug derivable), `409 BRAND_SLUG_EXISTS`.

---

#### `PUT /api/v1/admin/brands/{id}`
**Summary:** Update a brand.

**Request body:** same shape as create.

**Success response `200`:**
```json
{ "id": 3 }
```

**Error responses:** `404 BRAND_NOT_FOUND`, `400 VALIDATION_FAILED`, `409 BRAND_SLUG_EXISTS`.

---

#### `GET /api/v1/admin/attributes`
**Summary:** Every attribute, with its values and both locale names. Not paginated — the catalog only has a handful of attributes. Unlike the storefront filter facets (which only return `filterable: true` attributes), this includes specification-only attributes too (movement, water resistance) — staff need to see and edit them even though they never appear as a public filter. Each attribute's `id` and each value's `id` are meant to be used as-is as `attributeId` / `valueIds` in `POST /admin/products/{productId}/variants/preview` — no lookup step in between.

**Query params:**
| Name | Type | Required | Notes |
|---|---|---|---|
| `variantDefining` | boolean | No | Omit for all attributes; `true` for SKU-generating attributes only, `false` for specification-only attributes only |

**Success response `200`:**
```json
[
  {
    "id": 8, "code": "COLOR", "dataType": "LIST", "variantDefining": true, "filterable": true, "displayOrder": 1,
    "nameAr": "اللون", "nameEn": "Color",
    "values": [
      { "id": 201, "code": "GOLD", "hexColor": "#C9A227", "displayOrder": 1, "nameAr": "ذهبي", "nameEn": "Gold" },
      { "id": 202, "code": "SILVER", "hexColor": "#C0C0C0", "displayOrder": 2, "nameAr": "فضي", "nameEn": "Silver" }
    ]
  },
  {
    "id": 15, "code": "MOVEMENT", "dataType": "TEXT", "variantDefining": false, "filterable": false, "displayOrder": 2,
    "nameAr": "الحركة", "nameEn": "Movement", "values": []
  }
]
```

**Error responses:** none beyond the global conventions.

---

#### `POST /api/v1/admin/attributes`
**Summary:** Create an attribute, optionally with its allowed values in the same call. `variantDefining: true` generates SKUs (colour, size); `false` is specification-only (movement, water resistance) — this flag can never be changed on a later update, even if no variant actually uses the attribute yet; create a new attribute instead.

**Request body:**
```json
{
  "code": "COLOR", "dataType": "LIST", "variantDefining": true, "filterable": true, "displayOrder": 1,
  "translations": [ { "locale": "ar", "name": "اللون" }, { "locale": "en", "name": "Color" } ],
  "values": [
    {
      "id": null, "code": "GOLD", "hexColor": "#C9A227", "displayOrder": 1,
      "translations": [ { "locale": "ar", "name": "ذهبي" }, { "locale": "en", "name": "Gold" } ]
    }
  ]
}
```
`code` required, pattern `[A-Z0-9_]+`. `dataType` one of `LIST`/`TEXT`/`NUMBER`/`BOOLEAN` (defaults `LIST`). `translations` required non-empty; each `values[]` entry needs `code` (`[A-Z0-9_]+`) and non-empty `translations`.

**Success response `201`:**
```json
{ "id": 8 }
```

**Error responses:** `409 ATTRIBUTE_CODE_EXISTS`, `409 ATTRIBUTE_VALUE_CODE_EXISTS` (duplicate `code` within `values[]`).

---

#### `PUT /api/v1/admin/attributes/{id}`
**Summary:** Update an attribute and/or add/edit its values. A `values[]` entry with `id` set updates that value; `id: null` creates a new one. Values are merged, not replaced wholesale.

**Request body:** same shape as create.

**Success response `200`:**
```json
{ "id": 8 }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 404 | ATTRIBUTE_NOT_FOUND | No attribute with this id |
| 409 | ATTRIBUTE_CODE_EXISTS | Changing `code` to one already used by another attribute |
| 409 | ATTRIBUTE_IN_USE | Sending a `variantDefining` value that differs from the attribute's stored one on an update. Unconditional — the check does not actually verify any variant references the attribute; the only way to change the flag is to create a new attribute |
| 409 | ATTRIBUTE_VALUE_CODE_EXISTS | Duplicate `code` within `values[]` |

> `404 ATTRIBUTE_VALUE_NOT_FOUND` exists in the catalog but this service doesn't look values up by id here — an unrecognized `id` in `values[]` is treated as a new value.

---

## Cart & Checkout
Base path: `/api/v1/cart`, `/api/v1/orders`

### CartController

All cart endpoints are public — usable signed in (Bearer token) or as a guest via `X-Guest-Token`. When a Bearer token is present it takes priority over the header. The cart is recalculated from current prices/stock on every call; `warnings` reports what changed since items were added, and `checkoutReady` is `false` when a blocking warning is present (out of stock / unavailable / quantity reduced), as opposed to the non-blocking `PRICE_CHANGED`.

**`X-Guest-Token` is now issued and signed by the server** — call `POST /api/v1/cart/guest-token` once and store the result (a cookie, same as before); do not generate the UUID client-side anymore. Every endpoint below that accepts the header verifies its signature before touching the cart, so a stolen or guessed UUID alone is no longer enough to read or edit someone else's cart. Old, unsigned tokens (from before this changed) are still accepted for now — see `401 TOKEN_INVALID` in each endpoint's error table.

#### `POST /api/v1/cart/guest-token`
**Summary:** Issue a fresh, signed guest token. Call once, before the first cart action, if the browser does not already have one.

**Success response `200`:**
```json
{ "guestToken": "3fa1c8d0-e5b6-479a-8c2d-1e0f9b8a7c6d.kY3o2b1J9z8xW6vU5tS4rQ3pO2nM1lK0jI9hG8fE7d" }
```
Send this back as `X-Guest-Token` on every subsequent cart, shipping-quote and checkout call.

**Error responses:** none beyond the global conventions.

---

#### `GET /api/v1/cart`
**Summary:** Get the current cart, recalculated server-side.

**Headers:** `X-Guest-Token` (required only if not signed in).

**Success response `200`:**
```json
{
  "cartId": 501,
  "items": [
    {
      "itemId": 1201, "variantId": 88, "productId": 40, "slug": "orient-bambino-classic",
      "name": "Orient Bambino Classic", "variantSummary": "ذهبي / 42 مم", "sku": "ORB-42-GLD",
      "imageUrl": "https://cdn.velora.com/products/40/main.jpg",
      "unitPrice": 8500.0000, "priceAtAdd": 8200.0000, "priceChanged": true,
      "quantity": 1, "qtyAvailable": 6, "inStock": true, "lineTotal": 8500.0000
    }
  ],
  "itemCount": 1, "totalQuantity": 1, "subtotal": 8500.0000, "discountTotal": 0.0000,
  "assemblyTotal": 0.0000, "estimatedTotal": 8500.0000, "taxIncluded": 1108.7000, "couponCode": null,
  "warnings": [ { "code": "PRICE_CHANGED", "itemId": 1201, "sku": "ORB-42-GLD", "detail": "The price went up since you added this" } ],
  "checkoutReady": true
}
```

**Error responses:** `400 VALIDATION_FAILED` — not signed in and no `X-Guest-Token` sent. `401 TOKEN_INVALID` — the guest token's signature is wrong, or it's an unsigned legacy token and the transition flag is off.

---

#### `POST /api/v1/cart/items`
**Summary:** Add a variant to the cart (or increase quantity if the line already exists).

**Headers:** `X-Guest-Token` (required only if not signed in).

**Request body:**
```json
{ "variantId": "Long — required, the VARIANT id, never the product id", "quantity": "Integer — required, min 1, max 99" }
```

**Success response `200`:** `CartResponse` (shape above).

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | No guest token / not signed in, or cart already at 50 distinct lines |
| 401 | TOKEN_INVALID | Guest token signature is wrong, or unsigned and the transition flag is off |
| 404 | VARIANT_NOT_FOUND | Variant id does not exist |
| 409 | PRODUCT_NOT_PURCHASABLE | The variant's product is `MADE_TO_ORDER` or `CUSTOM_WORK` — only `READY_MADE` products go in the cart. Checked before `PRODUCT_NOT_ACTIVE`, so it is returned even for a draft |
| 409 | PRODUCT_NOT_ACTIVE | Variant or its product is archived / not active |
| 409 | STOCK_UNAVAILABLE | Requested quantity (plus any already in cart) exceeds available stock |

---

#### `PATCH /api/v1/cart/items/{itemId}`
**Summary:** Change a line's quantity.

**Headers:** `X-Guest-Token` (required only if not signed in).

**Request body:**
```json
{ "quantity": "Integer — required, min 1 (use DELETE to remove), max 99" }
```

**Success response `200`:** `CartResponse`.

**Error responses:** `400 VALIDATION_FAILED`, `401 TOKEN_INVALID` (guest token signature wrong or unsigned with the transition flag off), `404 CART_ITEM_NOT_FOUND`, `409 STOCK_UNAVAILABLE`.

---

#### `DELETE /api/v1/cart/items/{itemId}`
**Summary:** Remove a line from the cart.

**Headers:** `X-Guest-Token` (required only if not signed in).

**Success response `200`:** `CartResponse` (without the removed line).

**Error responses:** `400 VALIDATION_FAILED`, `401 TOKEN_INVALID` (guest token signature wrong or unsigned with the transition flag off), `404 CART_ITEM_NOT_FOUND`.

---

#### `DELETE /api/v1/cart`
**Summary:** Empty the cart (also clears any applied coupon).

**Headers:** `X-Guest-Token` (required only if not signed in).

**Success response `200`:**
```json
{
  "cartId": 501, "items": [], "itemCount": 0, "totalQuantity": 0,
  "subtotal": 0.0000, "discountTotal": 0.0000, "assemblyTotal": 0.0000, "estimatedTotal": 0.0000, "taxIncluded": 0.0000,
  "couponCode": null, "warnings": [], "checkoutReady": false
}
```

**Error responses:** `400 VALIDATION_FAILED`, `401 TOKEN_INVALID` (guest token signature wrong or unsigned with the transition flag off).

---

#### `POST /api/v1/cart/merge`
**Auth:** Intended to be Authenticated, but `/api/v1/cart/**` is covered by the blanket `permitAll()` rule for the cart module in `SecurityConfig`, so nothing at the gateway actually requires a Bearer token on this specific path.
**Summary:** Fold a guest cart into the signed-in account's cart, right after login. Quantities are added together and capped at available stock. If the guest token doesn't resolve to an active cart, the account cart is returned unchanged (not an error).

**Request body:**
```json
{ "guestToken": "String — required, the X-Guest-Token used before signing in" }
```

**Success response `200`:** `CartResponse` for the merged account cart.

**Error responses:** `401 TOKEN_INVALID` (`guestToken` signature is wrong, or unsigned and the transition flag is off). Note: an anonymous call does NOT get a clean `401 UNAUTHORIZED` — `CartController.merge()` reads `principal.id()` directly with no null check (unlike every other method on this controller), so a missing/invalid Bearer token causes a `NullPointerException` that the global handler reports as a generic `500 INTERNAL_ERROR`. Always send a valid Bearer token when calling this endpoint.

---

### CheckoutController

Turns a cart into an order in one transaction: reserves stock (guarded atomic update — fails cleanly if a line ran out), copies prices/address/contact info onto the order (snapshot, never a live reference), allocates any cart-level discount to lines via `MoneyUtils.allocate()`, computes tax per line then sums, retires the cart. Any failure after reservation rolls back the whole transaction including the stock holds. Cash on delivery is the only payment method in V1; a fresh order starts `fulfillmentStatus: PENDING`, `paymentStatus: PENDING`.

#### `POST /api/v1/orders`
**Auth:** Public (guest or signed-in)
**Summary:** Place an order from the current cart.

**Headers:**
- `X-Guest-Token` — required only if not signed in. Must be a token issued by `POST /api/v1/cart/guest-token` (or a pre-existing unsigned legacy token, while the transition flag is on) — its signature is verified before the cart is loaded.
- `Idempotency-Key` — optional, one UUID per checkout attempt. A repeat with the same key + same body returns the **same** order. Same key + different body is rejected. Same key while the first attempt is in flight is rejected as "already being processed." Same key after the first attempt failed is rejected — retry with a fresh key.

**Request body:**
```json
{
  "addressId": "Long — a saved address id, signed-in only (mutually exclusive with 'address')",
  "address": {
    "recipientName": "String — required, max 150",
    "phone": "String — required, e.g. 01012345678, normalized to E.164 server-side",
    "altPhone": "String — optional",
    "email": "String — optional, guest order confirmation only",
    "governorateId": "Long — required",
    "area": "String — optional, max 150",
    "streetAddress": "String — required, max 255",
    "building": "String — optional, max 50",
    "floor": "String — optional, max 20",
    "apartment": "String — optional, max 20",
    "landmark": "String — optional, max 255"
  },
  "paymentMethod": "String — optional, only 'COD' allowed, defaults to COD",
  "customerNote": "String — optional, max 500",
  "preferredDeliveryDate": "String — optional, ISO date, e.g. 2026-10-20",
  "preferredDeliverySlot": "String — optional: MORNING | AFTERNOON | EVENING. Needs preferredDeliveryDate"
}
```
Supply either `addressId` (signed-in) or `address` inline (required for guest checkout) — never both.

**Delivery preference.** `preferredDeliveryDate` and `preferredDeliverySlot` are what the customer would *like*: a request, not a booking. Staff agree the real appointment with them afterwards (`scheduledDeliveryAt`, see `PATCH /admin/orders/{id}/schedule`), and that is what the customer is told. The date must be today or later (**Cairo date**) and no more than 90 days ahead; a slot without a date is refused — all `400 VALIDATION_FAILED`, before any stock is reserved. It is deliberately not checked against the zone's `deliveryDaysMin`/`deliveryDaysMax`: those are parcel-courier estimates, and when furniture is delivered is agreed with the customer, not derived from them. Both fields are optional, and an order without them is unchanged.

**Shipping on the order** is calculated exactly as in `POST /api/v1/shipping/quote` (see that endpoint for the formula) and **frozen on the order**: `shippingCost`, `shippingCapApplied`, `shippingUncappedCost` and `shippingBreakdown` are a snapshot, so later price or cap changes never alter an existing order. Orders placed before shipping was priced per size class have `shippingBreakdown: null`, `shippingUncappedCost: null` and `shippingCapApplied: false` — render only `shippingCost` for those. `null` breakdown means "not recorded", not "no charge".

**Success response `201`:**
```json
{
  "id": 9042, "orderNumber": "VLR-260812-9042",
  "fulfillmentStatus": "PENDING", "paymentStatus": "PENDING", "paymentMethod": "COD", "currency": "EGP",
  "subtotal": 8500.0000, "discountTotal": 0.0000, "shippingCost": 0.0000,
  "shippingCapApplied": false, "shippingUncappedCost": 0.0000,
  "shippingBreakdown": [ { "sizeClass": "SMALL", "quantity": 1, "unitCost": 0.0000, "lineCost": 0.0000 } ],
  "codFee": 25.0000,
  "assemblyTotal": 0.0000,
  "grandTotal": 8525.0000, "taxTotal": 1108.7000, "netTotal": 7416.3000,
  "contactName": "Mohammed Hassan", "contactPhone": "+201012345678", "contactAltPhone": null, "contactEmail": "mohammed316@gmail.com",
  "shippingAddress": {
    "governorateName": "القاهرة", "cityName": "القاهرة الجديدة", "area": "القاهرة الجديدة",
    "streetAddress": "12 شارع التسعين", "building": "4", "floor": "3", "apartment": "12",
    "landmark": "بجوار مسجد النور", "formatted": "12 شارع التسعين، مبنى 4، الدور 3، شقة 12، القاهرة الجديدة، القاهرة"
  },
  "shippingZoneName": "Greater Cairo", "deliveryDaysMin": 1, "deliveryDaysMax": 3,
  "preferredDeliveryDate": "2026-10-20", "preferredDeliverySlot": "MORNING", "scheduledDeliveryAt": null,
  "customerNote": "اتصل قبل التوصيل",
  "items": [
    {
      "id": 15021, "variantId": 88, "productId": 40, "productSlug": "orient-bambino-classic",
      "name": "Orient Bambino Classic", "sku": "ORB-42-GLD", "variantSummary": "ذهبي / 42 مم",
      "imageUrl": "https://cdn.velora.com/products/40/main.jpg",
      "unitPrice": 8500.0000, "quantity": 1, "lineDiscount": 0.0000, "allocatedCartDiscount": 0.0000,
      "lineTotal": 8500.0000, "taxAmount": 1108.7000, "assemblyFee": 0.0000, "assemblyTotal": 0.0000, "quantityReturned": 0, "returnableQuantity": 1
    }
  ],
  "totalQuantity": 1,
  "timeline": [ { "kind": "FULFILLMENT", "from": null, "to": "PENDING", "note": "Order placed", "at": "2026-08-12T10:04:11Z" } ],
  "cancellable": true, "placedAt": "2026-08-12T10:04:11Z",
  "confirmedAt": null, "shippedAt": null, "deliveredAt": null, "cancelledAt": null, "cancelReason": null
}
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | CART_EMPTY | The cart has no items |
| 400 | INVALID_ADDRESS | Neither `addressId` nor `address` supplied |
| 400 | INVALID_PHONE_FORMAT | Inline address phone is not a valid Egyptian mobile number |
| 400 | VALIDATION_FAILED | Field validation failed, or a repeat `Idempotency-Key` with a different body, or the original attempt under that key failed |
| 401 | UNAUTHORIZED | `addressId` supplied while not signed in |
| 401 | TOKEN_INVALID | `X-Guest-Token` signature is wrong, or unsigned and the transition flag is off |
| 404 | RESOURCE_NOT_FOUND | `addressId` / `governorateId` doesn't exist, or a saved address doesn't belong to the caller (identical 404 either way) |
| 409 | STOCK_UNAVAILABLE | A cart line blocks checkout (out of stock, quantity reduced, reservation could not be granted) |
| 409 | GOVERNORATE_NOT_SERVED | VELORA does not deliver to the given governorate — it is closed (in no shipping zone, or in a zone with no rates). Checked for inline addresses and for a saved `addressId` alike, so an address saved before its governorate closed is refused too. Raised before stock is reserved |
| 409 | SHIPPING_SIZE_MISSING | A cart line's product has no `shippingSizeClass`; the `detail` names the SKU. Raised before stock is reserved, so nothing is held |
| 409 | SHIPPING_RATE_NOT_CONFIGURED | The resolved zone has no rate for a size class in the cart |
| 409 | PAYMENT_METHOD_UNAVAILABLE | `paymentMethod` is set to anything other than `COD` |
| 409 | DUPLICATE_ORDER | Same `Idempotency-Key` reused while the original request is still processing |

---

## Orders
Base path: `/api/v1/me/orders` (customer), `/api/v1/admin/orders` (admin)

`fulfillmentStatus` and `paymentStatus` are **two separate state machines** on every order. `fulfillmentStatus: DELIVERED` + `paymentStatus: PENDING` is the normal, correct state for a COD parcel awaiting courier cash remittance, not a bug.

`fulfillmentStatus` values: `PENDING, CONFIRMED, AWAITING_SCHEDULE, PROCESSING, SHIPPED, OUT_FOR_DELIVERY, DELIVERED, DELIVERY_FAILED, REFUSED_ON_DELIVERY, RETURNED_TO_SELLER, CANCELLED, RETURNED, PARTIALLY_RETURNED`.
`paymentStatus` values: `PENDING, AUTHORIZED, PAID, PARTIALLY_REFUNDED, REFUNDED, FAILED, EXPIRED`.

> **Scope note:** the domain model and error catalog (`RETURN_WINDOW_CLOSED`, `RETURN_QUANTITY_EXCEEDED`, `REFUND_EXCEEDS_ORDER_TOTAL`) anticipate customer-initiated returns and partial refunds, but no REST endpoint currently exercises them — there is no return/refund endpoint yet. Only pre-dispatch **cancellation** is exposed today.

### My Orders (`OrderController`)

#### `GET /api/v1/me/orders`
**Auth:** Authenticated (own orders only)
**Summary:** Paginated list of the caller's own orders, newest first.

**Query params:** `page` (default 0), `size` (default 10), `sort`.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 4821, "orderNumber": "VLR-260809-4821", "fulfillmentStatus": "OUT_FOR_DELIVERY", "paymentStatus": "PENDING",
      "paymentMethod": "COD", "grandTotal": 18450.0000, "itemCount": 2, "totalQuantity": 3,
      "contactName": "Mohammed Hassan", "contactPhone": "01012345678", "governorateName": "Cairo",
      "thumbnailUrl": "https://cdn.velora.com/products/watch-42mm-gold.jpg", "placedAt": "2026-08-09T14:22:05Z"
    }
  ],
  "page": 0, "size": 10, "totalElements": 7, "totalPages": 1, "first": true, "last": true, "empty": false
}
```

**Error responses:** `401 UNAUTHORIZED`.

---

#### `GET /api/v1/me/orders/{orderNumber}`
**Auth:** Authenticated (own orders only)
**Summary:** Full order detail including item lines and status timeline. Lookup scoped by `(orderNumber, customerId)` — another customer's order behaves identically to a nonexistent one.

**Success response `200`:**
```json
{
  "id": 4821, "orderNumber": "VLR-260809-4821", "fulfillmentStatus": "OUT_FOR_DELIVERY", "paymentStatus": "PENDING",
  "paymentMethod": "COD", "currency": "EGP",
  "subtotal": 19500.0000, "discountTotal": 1500.0000, "shippingCost": 150.0000,
  "shippingCapApplied": false, "shippingUncappedCost": null, "shippingBreakdown": null,
  "codFee": 50.0000,
  "assemblyTotal": 0.0000,
  "grandTotal": 18450.0000, "taxTotal": 2405.2174, "netTotal": 16044.7826,
  "contactName": "Mohammed Hassan", "contactPhone": "01012345678", "contactAltPhone": null, "contactEmail": "mohammed316@gmail.com",
  "shippingAddress": {
    "governorateName": "Cairo", "cityName": "Nasr City", "area": "Zone 7", "streetAddress": "12 Abbas El Akkad St",
    "building": "12", "floor": "4", "apartment": "9", "landmark": "Near City Stars",
    "formatted": "12 Abbas El Akkad St, building 12, floor 4, apt 9, Zone 7, Nasr City, Cairo (Near City Stars)"
  },
  "shippingZoneName": "Greater Cairo", "deliveryDaysMin": 1, "deliveryDaysMax": 3,
  "preferredDeliveryDate": null, "preferredDeliverySlot": null, "scheduledDeliveryAt": "2026-08-12T10:00:00+03:00",
  "customerNote": "الرجاء الاتصال قبل الوصول",
  "items": [
    {
      "id": 9931, "variantId": 512, "productId": 88, "productSlug": "velora-classic-42mm",
      "name": "ساعة فيلورا كلاسيك 42 مم", "sku": "VLR-WATCH-CLS-42-GLD", "variantSummary": "ذهبي / 42 مم",
      "imageUrl": "https://cdn.velora.com/products/watch-42mm-gold.jpg",
      "unitPrice": 9750.0000, "quantity": 2, "lineDiscount": 0.0000, "allocatedCartDiscount": 1500.0000,
      "lineTotal": 19500.0000, "taxAmount": 2405.2174, "assemblyFee": 0.0000, "assemblyTotal": 0.0000, "quantityReturned": 0, "returnableQuantity": 2
    }
  ],
  "totalQuantity": 2,
  "timeline": [
    { "kind": "FULFILLMENT", "from": "PENDING", "to": "CONFIRMED", "note": "Confirmed by phone", "at": "2026-08-09T15:00:00Z" },
    { "kind": "FULFILLMENT", "from": "PROCESSING", "to": "SHIPPED", "note": null, "at": "2026-08-10T09:30:00Z" }
  ],
  "cancellable": false, "placedAt": "2026-08-09T14:22:05Z", "confirmedAt": "2026-08-09T15:00:00Z",
  "shippedAt": "2026-08-10T09:30:00Z", "deliveredAt": null, "cancelledAt": null, "cancelReason": null
}
```

**Error responses:** `401 UNAUTHORIZED`, `404 ORDER_NOT_FOUND` (no such order, or belongs to another customer).

---

#### `POST /api/v1/me/orders/{orderNumber}/cancel`
**Auth:** Authenticated (own orders only)
**Summary:** Customer self-cancellation, allowed only until dispatch (`fulfillmentStatus` not yet `SHIPPED`+). Releases the stock reservation.

**Request body:**
```json
{ "reason": "غيرت رأيي" }
```
`reason`: optional, max 255 chars.

**Success response `200`:** order detail with `fulfillmentStatus: "CANCELLED"`, `cancellable: false`, `cancelledAt` set, `cancelReason` populated, new timeline entry.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `reason` exceeds 255 chars |
| 404 | ORDER_NOT_FOUND | No such order, or belongs to another customer |
| 409 | ORDER_CANNOT_BE_CANCELLED | Order already dispatched (`SHIPPED`+) or already `CANCELLED` |
| 409 | INVALID_STATUS_TRANSITION | Defensive fallback if the transition is otherwise illegal |

---

### Admin — Orders (`AdminOrderController`)

#### `GET /api/v1/admin/orders`
**Summary:** List orders, optionally filtered by fulfilment status or customer phone (normalized to E.164 before matching). `phone` takes precedence over `status` if both given.

**Query params:** `status`, `phone`, `page` (default 0), `size` (default 20), `sort`.

**Success response `200`:** `PageResponse<OrderSummaryResponse>` (same row shape as the customer list).

**Error responses:** `400 INVALID_PARAMETER` — `status` not a recognized value.

---

#### `GET /api/v1/admin/orders/{orderId}`
**Summary:** Full order detail by numeric id. No ownership scoping — any admin can view any order.

**Success response `200`:** same `OrderResponse` shape as the customer detail endpoint.

**Error responses:** `404 ORDER_NOT_FOUND`.

---

#### `POST /api/v1/admin/orders/{orderId}/confirm`
**Summary:** Confirms the order (`PENDING` → `CONFIRMED`), typically after the COD phone call. Records who confirmed and when.

**Query params:** `note` (optional, defaults to `"Confirmed by phone"`).

**Success response `200`:** `OrderResponse` with `fulfillmentStatus: "CONFIRMED"`, `confirmedAt` set, new timeline entry.

**Error responses:** `404 ORDER_NOT_FOUND`, `409 INVALID_STATUS_TRANSITION` (not currently `PENDING`).

---

#### `PATCH /api/v1/admin/orders/{orderId}/fulfillment-status`
**Summary:** Move to a new `fulfillmentStatus`. Transitions enforced server-side by `OrderStatusMachine`. `SHIPPED` commits the stock reservation for good. `CANCELLED`/`RETURNED_TO_SELLER` release any still-held reservation. Reaching `DELIVERED` issues the invoice in the same transaction. `note` is **required** for `DELIVERY_FAILED`, `REFUSED_ON_DELIVERY`, `RETURNED_TO_SELLER`, `CANCELLED`.

Legal transitions:
| From | To (one of) |
|---|---|
| `PENDING` | `CONFIRMED`, `CANCELLED` |
| `CONFIRMED` | `AWAITING_SCHEDULE`, `PROCESSING`, `CANCELLED` |
| `AWAITING_SCHEDULE` | `PROCESSING`, `CANCELLED` |
| `PROCESSING` | `SHIPPED`, `CANCELLED` |
| `SHIPPED` | `OUT_FOR_DELIVERY`, `DELIVERY_FAILED`, `RETURNED_TO_SELLER` |
| `OUT_FOR_DELIVERY` | `DELIVERED`, `DELIVERY_FAILED`, `REFUSED_ON_DELIVERY` |
| `DELIVERY_FAILED` | `OUT_FOR_DELIVERY`, `REFUSED_ON_DELIVERY`, `RETURNED_TO_SELLER` |
| `REFUSED_ON_DELIVERY` | `RETURNED_TO_SELLER` |
| `DELIVERED` | `RETURNED`, `PARTIALLY_RETURNED` |
| `PARTIALLY_RETURNED` | `RETURNED` |
| `CANCELLED` / `RETURNED` / `RETURNED_TO_SELLER` | *(terminal)* |

**Request body:**
```json
{ "status": "SHIPPED", "note": "العميل لم يرد على الهاتف" }
```
`status`: required, one of the fulfilment enum values. `note`: required (non-blank, max 500) for `DELIVERY_FAILED`/`REFUSED_ON_DELIVERY`/`RETURNED_TO_SELLER`/`CANCELLED`, optional otherwise.

**Success response `200`:** `OrderResponse` with updated status, relevant timestamp set, new timeline entry.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `status` blank, `note` required but missing, or `note` too long |
| 400 | INVALID_PARAMETER | `status` not a recognized `FulfillmentStatus` |
| 404 | ORDER_NOT_FOUND | No order with this id |
| 409 | INVALID_STATUS_TRANSITION | Transition not allowed from the current status |
| 409 | DELIVERY_NOT_SCHEDULED | `AWAITING_SCHEDULE` → `PROCESSING` while the order has no `scheduledDeliveryAt`. The move **is** allowed — a date is missing. Show the `detail` to the user and send them to `PATCH /schedule`; do not present it as a broken order |

**`AWAITING_SCHEDULE`** sits between `CONFIRMED` and `PROCESSING`: confirmed, waiting for a delivery date to be agreed with the customer. For furniture the date is agreed *before* the goods leave the warehouse, because it decides when they ship. It is **optional** — `CONFIRMED` may go straight to `PROCESSING` with no date. Nothing has left the warehouse in this status, so the order can still be cancelled (by staff or by the customer) and its stock stays reserved for it; cancelling releases the reservation. It is the only status that needs a date to move on, and only towards `PROCESSING`. Everything after it is unchanged: `SHIPPED` still takes the stock for good, and `DELIVERED` still issues the invoice.

---

#### `PATCH /api/v1/admin/orders/{orderId}/schedule`
**Summary:** Set or move the delivery appointment agreed with the customer. Audited (`ORDER_DELIVERY_SCHEDULED`, old and new, with who and why).

**Request body:**
```json
{ "scheduledDeliveryAt": "2026-10-12T10:00:00+03:00", "note": "العميل طلب الخميس بعد الظهر" }
```
`scheduledDeliveryAt` required, an ISO-8601 date-time **with its UTC offset**, and **in the future**. `note` optional, max 500; it goes to the audit log (e.g. why the appointment moved).

**It does not change the order's status.** An order in `AWAITING_SCHEDULE` stays there until staff move it on with `PATCH /fulfillment-status`, which now succeeds because the date is set. Setting the same date again changes nothing and records nothing.

**Allowed in:** `CONFIRMED`, `AWAITING_SCHEDULE`, `PROCESSING`, `SHIPPED`, `OUT_FOR_DELIVERY`, `DELIVERY_FAILED`. The last one matters most: after a failed attempt, moving the appointment is the routine next step. **Refused in:** `PENDING` (confirm the order first) and every final status.

**Success response `200`:** the full `OrderResponse`, with `scheduledDeliveryAt` set.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `scheduledDeliveryAt` missing, or not in the future |
| 404 | ORDER_NOT_FOUND | No order with this id |
| 409 | ORDER_NOT_SCHEDULABLE | The order is `PENDING` ("Confirm the order before setting its delivery date") or in a final status. The status is checked before the date, so a past date is only reported for an order that could be scheduled |

---

#### `PATCH /api/v1/admin/orders/{orderId}/payment-status`
**Summary:** Manually set the payment status — normally driven by courier COD remittance batches, kept available for out-of-band settlements. Independent of `fulfillmentStatus`; does not touch stock or invoices.

Legal transitions:
| From | To (one of) |
|---|---|
| `PENDING` | `AUTHORIZED`, `PAID`, `FAILED`, `EXPIRED` |
| `AUTHORIZED` | `PAID`, `FAILED`, `EXPIRED` |
| `PAID` | `PARTIALLY_REFUNDED`, `REFUNDED` |
| `PARTIALLY_REFUNDED` | `REFUNDED` |
| `FAILED` / `EXPIRED` | `PENDING` |
| `REFUNDED` | *(terminal)* |

**Query params:** `status` (required, one of the payment enum values), `note` (optional).

**Success response `200`:** `OrderResponse` with updated `paymentStatus`, new timeline entry.

**Error responses:** `400 INVALID_PARAMETER` for an unknown `status` value (the `detail` lists the valid values), `404 ORDER_NOT_FOUND`, `409 INVALID_STATUS_TRANSITION`.

---

#### `POST /api/v1/admin/orders/{orderId}/cancel`
**Summary:** Staff-initiated cancellation. Not gated by the customer-side `isCancellable()` check — goes straight to `OrderStatusMachine`, so it's rejected once `SHIPPED`+ same as the transition table above.

**Request body:**
```json
{ "reason": "Out of stock — supplier could not fulfil" }
```
`reason`: optional, max 255 chars.

**Success response `200`:** `OrderResponse` with `fulfillmentStatus: "CANCELLED"`, `cancelledAt` set, `cancelReason` populated, new timeline entry.

**Error responses:** `400 VALIDATION_FAILED`, `404 ORDER_NOT_FOUND`, `409 INVALID_STATUS_TRANSITION`.

### Assembly fee (money rules)

- `assemblyFee` lives on the **product** (`requiresAssembly` + a per-piece, tax-inclusive fee). A line's assembly is `assemblyFee × quantity`; the order's `assemblyTotal` is the sum over its lines.
- It is **frozen at purchase**: `order_item.assemblyFee` (per piece) and `order.assemblyTotal`. Editing the product afterwards never changes an existing order.
- It is part of `grandTotal` (`subtotal − discount + shippingCost + codFee + assemblyTotal`). It is **outside the cart discount**: the discount applies to goods only and none of it is allocated to assembly. `subtotal` stays goods-only.
- Tax is **extracted**, not added: per line, at that line's own `tax_rate`, then summed into `taxTotal`. `netTotal = grandTotal − taxTotal`. **Pending accountant confirmation** that assembly is taxable at the goods rate (marked `TODO(accountant)` in `CheckoutService`); shipping and the COD fee are still treated as untaxed.
- Assembly is not refunded by a partial return automatically (a return refunds goods value only) — decide that with the accountant before fees are non-zero.
- Fees are `0` for now, so every figure is unchanged until a fee is set.

---

## Customers & Addresses
Base path: `/api/v1/me/addresses` (customer), `/api/v1/admin/customers` (admin)

Address phone fields are normalized to E.164 on write but rendered back in local Egyptian format (e.g. `01012345678`) in every response. Admin customer responses also render full, unmasked local-format phone numbers — these endpoints are admin-only and staff need the real number to call the customer.

### AddressController — `/api/v1/me/addresses`
**Auth:** Authenticated. Every lookup is scoped to the caller — an address id belonging to another customer returns `404 RESOURCE_NOT_FOUND`, identical to a nonexistent id.

#### `GET /api/v1/me/addresses`
**Summary:** List the caller's saved addresses, default address first.

**Success response `200`:**
```json
[
  {
    "id": 41, "label": "HOME", "recipientName": "محمد أحمد", "phone": "01012345678", "altPhone": null,
    "governorateId": 3, "governorateName": "القاهرة", "area": "المنيا الجديدة", "streetAddress": "شارع الجمهورية",
    "building": "12", "floor": "3", "apartment": "5", "landmark": "بجوار مسجد النور", "isDefault": true,
    "formatted": "شارع الجمهورية, building 12, floor 3, apt 5, المنيا الجديدة (بجوار مسجد النور)"
  }
]
```

**Error responses:** `401 UNAUTHORIZED`.

---

#### `POST /api/v1/me/addresses`
**Summary:** Add an address to the caller's address book. The first address ever saved becomes the default automatically, regardless of `makeDefault`.

**Request body:**
```json
{
  "label": "string, max 30 — HOME | WORK | OTHER",
  "recipientName": "string, required, max 150",
  "phone": "string, required — Egyptian mobile",
  "altPhone": "string, optional — Egyptian mobile",
  "governorateId": "number, required",
  "area": "string, optional, max 150",
  "streetAddress": "string, required, max 255",
  "building": "string, optional, max 50",
  "floor": "string, optional, max 20",
  "apartment": "string, optional, max 20",
  "landmark": "string, optional, max 255",
  "makeDefault": "boolean, optional"
}
```

**Success response `201`:** the created address (same shape as the list item above).

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | Bean validation fails, or the customer already has 10 saved addresses |
| 400 | INVALID_PHONE_FORMAT | `phone`/`altPhone` doesn't normalize to a valid Egyptian mobile number |
| 404 | RESOURCE_NOT_FOUND | `governorateId` doesn't exist |
| 409 | GOVERNORATE_NOT_SERVED | The governorate is closed for delivery (in no shipping zone). Applies to `PUT` as well |

---

#### `PUT /api/v1/me/addresses/{addressId}`
**Summary:** Replace the fields of one of the caller's saved addresses.

**Request body:** same shape as `POST`.

**Success response `200`:** the updated address.

**Error responses:** same as `POST`, plus `404 RESOURCE_NOT_FOUND` if `addressId` doesn't exist/belong to the caller.

---

#### `DELETE /api/v1/me/addresses/{addressId}`
**Summary:** Soft-delete a saved address. If it was the default, the next most-recent remaining address is promoted automatically. Past orders keep their own copied snapshot, unaffected.

**Success response `204`:** empty body.

**Error responses:** `404 RESOURCE_NOT_FOUND`.

---

#### `PUT /api/v1/me/addresses/{addressId}/default`
**Summary:** Make this address the caller's default (clears the flag on any other saved address).

**Success response `200`:** the updated address, `isDefault: true`.

**Error responses:** `404 RESOURCE_NOT_FOUND`.

---

### AdminCustomerController — `/api/v1/admin/customers`

#### `GET /api/v1/admin/customers`
**Summary:** Paginated customer list with order counts and lifetime value. Cancelled orders excluded from both `orderCount` and `totalSpent`.

**Query params:** `search` (name/phone/email; a phone-shaped input is normalized to E.164 before matching), `sort` (`spent_desc`, `orders_desc`, `recent_order`, `name`), `page`, `size` (default 25), Pageable `sort`.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 101, "name": "محمد أحمد", "phone": "01012345678", "email": "mohamed@example.com",
      "phoneVerified": true, "orderCount": 6, "totalSpent": 24500.0000,
      "lastOrderAt": "2026-08-01T14:22:00Z", "registeredAt": "2025-03-11T09:10:00Z", "status": "ACTIVE"
    }
  ],
  "page": 0, "size": 25, "totalElements": 137, "totalPages": 6, "first": true, "last": false, "empty": false
}
```

**Error responses:** none beyond the global auth cases.

---

#### `GET /api/v1/admin/customers/{customerId}`
**Summary:** One customer in full — profile, purchase totals, saved addresses, 10 most recent orders. `purchases.failedOrders` counts refusals/failed COD deliveries.

**Success response `200`:**
```json
{
  "id": 101, "firstName": "محمد", "lastName": "أحمد", "phone": "01012345678", "email": "mohamed@example.com",
  "phoneVerified": true, "emailVerified": true, "status": "ACTIVE", "locale": "ar",
  "registeredAt": "2025-03-11T09:10:00Z", "lastLoginAt": "2026-08-10T18:45:00Z", "roles": ["CUSTOMER"],
  "purchases": {
    "totalOrders": 6, "deliveredOrders": 4, "failedOrders": 1, "cancelledOrders": 1,
    "totalSpent": 24500.0000, "averageOrderValue": 4083.33,
    "firstOrderAt": "2025-04-02T10:00:00Z", "lastOrderAt": "2026-08-01T14:22:00Z"
  },
  "addresses": [
    { "id": 41, "label": "HOME", "recipientName": "محمد أحمد", "phone": "01012345678", "governorate": "القاهرة", "formatted": "شارع الجمهورية, building 12, floor 3, apt 5, المنيا الجديدة (بجوار مسجد النور)", "isDefault": true }
  ],
  "recentOrders": [
    { "id": 5231, "orderNumber": "VLR-260801-5231", "fulfillmentStatus": "DELIVERED", "paymentStatus": "PAID", "grandTotal": 4500.0000, "itemCount": 2, "placedAt": "2026-08-01T14:22:00Z" }
  ]
}
```

**Error responses:** `404 RESOURCE_NOT_FOUND` — no user exists with this id.

---

## Inventory — Admin
Base path: `/api/v1/admin/inventory`

Stock is always three numbers: `qtyOnHand`, `qtyReserved`, and derived `qtyAvailable = qtyOnHand - qtyReserved` (never stored). Every write endpoint appends a `stock_movement` row. Writes are guarded by `@Version` optimistic locking; a lost race surfaces as `409 CONCURRENT_STOCK_CHANGE` — the client should retry.

There is no "receive return" / "restock after inspection" endpoint pair here — only supplier receipt (`/receive`) and manual adjustment (`/adjust`). The movement types `RETURN_SELLABLE`/`RETURN_DAMAGED` exist in the ledger but are written exclusively by the order/returns flow, not by admins; passing either (or `SALE`/`CANCELLATION_RESTOCK`) as `movementType` on `/adjust` is rejected with `MOVEMENT_TYPE_NOT_MANUAL`.

### `GET /api/v1/admin/inventory/{variantId}`
**Summary:** Stock position for one variant.

**Success response `200`:**
```json
{
  "variantId": 42, "sku": "WCH-ROL-SUB-41-BLK", "productName": "روليكس سبمارينر", "variantSummary": "أسود / 41 مم",
  "qtyOnHand": 12, "qtyReserved": 3, "qtyAvailable": 9, "minStockLevel": 3,
  "lowStock": false, "outOfStock": false, "updatedAt": "2026-08-12T09:15:00Z"
}
```

**Error responses:** `404 VARIANT_NOT_FOUND`, `409 INVENTORY_RECORD_MISSING`.

---

### `GET /api/v1/admin/inventory/low-stock`
**Summary:** Variants at or below their `minStockLevel`, ordered by scarcity. Plain array, not paginated.

**Success response `200`:** array of the stock-position shape above, each with `lowStock: true`.

---

### `POST /api/v1/admin/inventory/{variantId}/receive`
**Summary:** Record goods received from a supplier. Always increases `qtyOnHand`; writes a `PURCHASE_RECEIVED` movement.

**Request body:**
```json
{ "quantity": 20, "reference": "PO-2026-0042", "note": "Restock ahead of Ramadan launch" }
```
`quantity`: required, positive. `reference`: optional, max 60. `note`: optional, max 500, defaults to `"Goods received"`.

**Success response `200`:** updated stock-position shape.

**Error responses:** `400 VALIDATION_FAILED`, `404 VARIANT_NOT_FOUND`, `409 INVENTORY_RECORD_MISSING`, `409 CONCURRENT_STOCK_CHANGE`.

---

### `POST /api/v1/admin/inventory/{variantId}/adjust`
**Summary:** Manual correction to on-hand stock (stocktake, breakage, a found box). A reason is mandatory. Refused if the result would drop `qtyOnHand` below `qtyReserved` or below zero.

**Request body:**
```json
{ "quantityDelta": -2, "reason": "Physical count correction after stocktake", "movementType": "MANUAL_ADJUSTMENT" }
```
`quantityDelta`: required, signed, non-zero. `reason`: required, non-blank, max 500. `movementType`: optional, one of `MANUAL_ADJUSTMENT` (default), `DAMAGE_WRITEOFF`, `PURCHASE_RECEIVED` — any order-flow-only value (`SALE`, `RETURN_SELLABLE`, `RETURN_DAMAGED`, `CANCELLATION_RESTOCK`) is rejected.

**Success response `200`:** updated stock-position shape.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `reason` blank/too long, `quantityDelta` missing/zero, or invalid `movementType` |
| 400 | NEGATIVE_STOCK | Resulting `qtyOnHand` would go below zero |
| 400 | MOVEMENT_TYPE_NOT_MANUAL | `movementType` is order-flow-only |
| 404 | VARIANT_NOT_FOUND | No variant with this id |
| 409 | STOCK_BELOW_RESERVED | Resulting `qtyOnHand` would drop below `qtyReserved` |
| 409 | INVENTORY_RECORD_MISSING | Variant has no inventory row |
| 409 | CONCURRENT_STOCK_CHANGE | Optimistic-lock conflict — retry |

---

### `GET /api/v1/admin/inventory/movements`
**Summary:** Append-only stock movement ledger, newest first. Omit `variantId` for the full ledger.

**Query params:** `variantId` (optional), `page` (default 0), `size` (default 50), `sort`.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 981, "variantId": 42, "sku": "WCH-ROL-SUB-41-BLK", "movementType": "MANUAL_ADJUSTMENT",
      "quantityDelta": -2, "qtyAfter": 10, "referenceType": "ADJUSTMENT", "referenceId": null,
      "reason": "Physical count correction after stocktake", "actorId": 7, "createdAt": "2026-08-12T10:04:11Z"
    }
  ],
  "page": 0, "size": 50, "totalElements": 2, "totalPages": 1, "first": true, "last": true, "empty": false
}
```
An unrecognized `variantId` simply yields an empty page.

---

## Invoices
Base path: `/api/v1/admin/invoices` (admin), `/api/v1/me/invoices` (customer)

Invoices are **immutable once issued** — there is no update endpoint. Numbering (`VLR-INV-{year}-{sequence}`) is gapless and issued automatically when an order reaches `DELIVERED`; the admin `issue` endpoint exists only to catch orders that slipped through, and is idempotent. The only correction mechanism exposed is **cancellation** (a status flag — the row and number are never removed); there is no separate credit-note endpoint here. No dedicated `INVOICE_NOT_FOUND` code exists — a missing/inaccessible invoice uses the generic `RESOURCE_NOT_FOUND`.

**Assembly and COD fee on the invoice and PDF.** `assemblyTotal` and `codFee` are frozen onto the invoice from the order when it is issued (columns `invoice.assembly_total`, `invoice.cod_fee`; invoices issued before they existed were backfilled from their order). The PDF shows a **التركيب** row and a **رسوم الدفع عند الاستلام** row after the shipping row, each **only when above zero**. Both are inside `grandTotal`; the assembly's tax is inside `taxTotal`.

### AdminInvoiceController

#### `GET /api/v1/admin/invoices`
**Summary:** List all invoices, newest first.

**Query params:** `page` (default 0), `size` (default 20), `sort`.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 551, "invoiceNumber": "VLR-INV-2026-000001", "status": "ISSUED", "orderId": 2044, "orderNumber": "VLR-260810-2044",
      "buyerName": "Mostafa Yehia", "buyerPhone": "01012345678",
      "grandTotal": "4250.0000", "taxTotal": "553.6200", "netTotal": "3696.3800", "currency": "EGP",
      "pdfUrl": "https://storage.velora.com/invoices/VLR-INV-2026-000001.pdf",
      "issuedAt": "2026-08-10T09:15:22Z", "cancelReason": null
    }
  ],
  "page": 0, "size": 20, "totalElements": 137, "totalPages": 7, "first": true, "last": false, "empty": false
}
```

---

#### `GET /api/v1/admin/invoices/{invoiceId}`
**Summary:** Fetch one invoice by internal id.

**Success response `200`:** single invoice object (shape above).

**Error responses:** `404 RESOURCE_NOT_FOUND`.

---

#### `GET /api/v1/admin/invoices/{invoiceId}/pdf`
**Summary:** Download the invoice PDF, rendered fresh from the stored snapshot every time (byte-identical even if the store profile or prices changed since issuance).

**Success response `200`:** binary PDF. `Content-Type: application/pdf`; `Content-Disposition: inline; filename="VLR-INV-2026-000001.pdf"`.

**Error responses:** `404 RESOURCE_NOT_FOUND`, `404 ORDER_NOT_FOUND` (underlying order couldn't be reloaded — data integrity edge case).

---

#### `POST /api/v1/admin/invoices/issue/{orderId}`
**Summary:** Manually issue an invoice for a delivered order that has none. Idempotent — if the order already has an invoice, that one is returned rather than consuming a new number.

**Success response `200`:** the issued invoice.

**Error responses:** `404 ORDER_NOT_FOUND`, `409 INVALID_STATUS_TRANSITION` (order not `DELIVERED`).

---

#### `POST /api/v1/admin/invoices/{invoiceId}/cancel`
**Summary:** Void an issued invoice. The number stays consumed; status becomes `CANCELLED`.

**Request body:**
```json
{ "reason": "خطأ في بيانات العميل" }
```
`reason`: required, non-blank, max 255.

**Success response `200`:** the invoice with `status: "CANCELLED"`, `cancelReason` populated.

**Error responses:** `400 VALIDATION_FAILED`, `404 RESOURCE_NOT_FOUND`, `409 INVALID_STATUS_TRANSITION` (already cancelled).

---

#### `GET /api/v1/admin/invoices/reconciliation/uninvoiced`
**Summary:** Reconciliation check — delivered orders with no invoice. Should always be empty; a non-empty result means a delivered order slipped through, fixed by calling `issue/{orderId}`.

**Success response `200`:**
```json
{ "count": 0, "orderIds": [] }
```

---

### CustomerInvoiceController

#### `GET /api/v1/me/invoices/{invoiceNumber}/pdf`
**Auth:** Authenticated (own invoices only)
**Summary:** Download the caller's own invoice PDF by invoice number, scoped server-side. A nonexistent number and one belonging to another customer both produce identical `404 RESOURCE_NOT_FOUND`.

**Success response `200`:** binary PDF, same headers as the admin PDF endpoint.

**Error responses:** `401 UNAUTHORIZED`, `404 RESOURCE_NOT_FOUND`.

---

## Shipping & Geography
Base paths: `/api/v1/shipping`, `/api/v1/geo`, `/api/v1/admin/shipping`

Response language follows `Accept-Language` (`ar` default, or `en`) — not a query parameter.

### ShippingController

#### `GET /api/v1/shipping/governorates`
**Auth:** Public. **No cart, no guest token.**
**Summary:** Delivery fee and delivery estimate for every governorate we deliver to — for "delivery in X–Y days / shipping cost" on the product page. Response language follows `Accept-Language`.

**Query params:** `sizeClass` — optional, `SMALL` \| `MEDIUM` \| `LARGE`; pass the product's `shippingSizeClass`. Any other value → `400 INVALID_PARAMETER`.

**What `shippingCost` is.** The zone's configured fee for **one unit** of `sizeClass`, capped at the zone's `maxShippingCost`. It is the **base fee only**: it does not include quantity (the cart multiplies per unit and caps the total), the COD fee, or assembly. Weight and the old free-shipping threshold are not used anywhere in shipping, so they do not appear. With no `sizeClass`, `shippingCost` is the cheapest size's fee ("from" price) and `sizeClass` is absent. The price for a real cart still comes from `POST /api/v1/shipping/quote`; it uses the same rates and cap.

**Free.** `free` is `true` exactly when `shippingCost` is `0`. Shipping is free only where the governorate's configured fee is 0 (today Cairo, Giza, Qalyubia for every size); it is never free "in general".

**Closed governorates are omitted** (in no zone, or in a zone with no active rate — the cases where quote and checkout answer `GOVERNORATE_NOT_SERVED`; today South Sinai, Aswan, Luxor). If the customer's governorate is absent from this list, treat it as not served. For the address form's full list with `served: false` entries use `GET /api/v1/geo/governorates`. Order: display order.

**Success response `200`** — array (not paginated) of:
```json
{
  "id": 4, "code": "ALX", "name": "Alexandria", "zoneName": "Alexandria",
  "sizeClass": "MEDIUM", "shippingCost": 250.0000, "free": false,
  "shippingRates": [
    { "sizeClass": "LARGE", "unitCost": 450.0000 },
    { "sizeClass": "MEDIUM", "unitCost": 250.0000 },
    { "sizeClass": "SMALL", "unitCost": 120.0000 }
  ],
  "maxShippingCost": 1500.0000, "deliveryDaysMin": 2, "deliveryDaysMax": 4
}
```
| Field | Type | Nullable |
|---|---|---|
| `id` | number | no |
| `code` | string | no |
| `name`, `zoneName` | string (localized) | no |
| `sizeClass` | `SMALL`\|`MEDIUM`\|`LARGE` | yes — absent when the param was not sent |
| `shippingCost` | number, EGP, 4 decimals | yes — null only when the zone has no rate for the requested size (then `free` is `false`) |
| `free` | boolean | no |
| `shippingRates` | array of `{sizeClass, unitCost}` | no |
| `maxShippingCost` | number | yes — null when the zone is uncapped |
| `deliveryDaysMin`, `deliveryDaysMax` | integer | no |

**Errors:** `400 INVALID_PARAMETER` (bad `sizeClass`). No auth errors; no 404/409 — a closed governorate is simply not in the list.

---

#### `POST /api/v1/shipping/quote`
**Auth:** Public — no token required even for signed-in customers, used during guest checkout.
**Summary:** Quote delivery cost and estimate for the current cart to a governorate. Cash-on-delivery assumed. Cheap enough to call on every governorate change.

**How the cost is calculated** (the same calculation places an order):
1. Every cart line is classified by its **product's** `shippingSizeClass` (`SMALL` \| `MEDIUM` \| `LARGE`).
2. Each size class costs `unitCost(destination zone, size) × quantity`, where quantity is the total units of that size in the cart.
3. `uncappedCost` is the sum of those lines.
4. If the zone has a `maxShippingCost` and `uncappedCost` is **above** it, `shippingCost` is the cap and `shippingCapApplied` is `true`. Otherwise `shippingCost = uncappedCost`. A total exactly equal to the cap is not "capped".
5. `codFee` is added on top of `shippingCost` in `estimatedTotal` and is never capped.
6. `assemblyTotal` — the per-piece assembly fee × quantity of every cart line whose product requires assembly — is added to `estimatedTotal` as well (`subtotal + assemblyTotal + shippingCost + codFee`). It is `0` when nothing in the cart needs assembly. It is not shipping and is never capped.

`breakdown` always shows the real, uncapped lines (largest size first) so the screen can explain the number. Weight and the old free-shipping threshold are **no longer used**: `totalWeightGrams` is informational, `freeShippingThreshold` and `amountToFreeShipping` are always `null`, and `freeShippingApplied` is simply "`shippingCost` is zero" (Greater Cairo — free for every cart, no minimum).

Initial prices, EGP per unit, cap 1500 in every zone:

| Zone | SMALL | MEDIUM | LARGE |
|---|---|---|---|
| `GREATER_CAIRO` (Cairo, Giza, Qalyubia) | 0 | 0 | 0 |
| `DELTA` | 100 | 200 | 400 |
| `ALEXANDRIA` | 120 | 250 | 450 |
| `CANAL` (Port Said, Ismailia, Suez) | 120 | 250 | 450 |
| `UPPER_EGYPT` (Beni Suef, Faiyum, Minya, Asyut, Sohag, Qena) | 150 | 300 | 550 |
| `REMOTE` (North Sinai, Red Sea, New Valley, Matrouh) | 200 | 400 | 700 |

`REMOTE` is an estimate pending a courier contract. Admin can change any of these — see `PUT /api/v1/admin/shipping/rates`.

**Headers:** `Authorization` (optional — resolves the caller's own cart), `X-Guest-Token` (optional — resolves a guest cart; signature verified the same as on cart endpoints), `Accept-Language` (optional).

**Request body:**
```json
{ "governorateId": "Long — required", "cartId": "Long — optional, defaults to the caller's active cart" }
```

**Success response `200`:**
```json
{
  "governorateId": 8, "governorateName": "أسيوط", "zoneName": "صعيد مصر",
  "shippingCost": "1500.00", "shippingCapApplied": true, "uncappedCost": "2950.00",
  "breakdown": [
    { "sizeClass": "LARGE", "quantity": 4, "unitCost": "550.00", "lineCost": "2200.00" },
    { "sizeClass": "SMALL", "quantity": 5, "unitCost": "150.00", "lineCost": "750.00" }
  ],
  "codFee": "0.00", "assemblyTotal": "0.00",
  "freeShippingApplied": false, "freeShippingThreshold": null, "amountToFreeShipping": null,
  "deliveryDaysMin": 2, "deliveryDaysMax": 5,
  "orderSubtotal": "42000.00", "totalWeightGrams": 3400, "estimatedTotal": "43500.00"
}
```
`baseCost` was removed from this response — `uncappedCost` replaces it.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `governorateId` missing/null |
| 400 | CART_EMPTY | No cart could be resolved, or the resolved/explicit cart isn't `ACTIVE` |
| 401 | TOKEN_INVALID | `X-Guest-Token` signature is wrong, or unsigned and the transition flag is off |
| 404 | RESOURCE_NOT_FOUND | `governorateId` doesn't match any governorate |
| 409 | GOVERNORATE_NOT_SERVED | The governorate is closed for delivery (in no shipping zone, or in a zone with no rates) |
| 409 | SHIPPING_SIZE_MISSING | A cart line's product has no `shippingSizeClass`; the `detail` names the SKU. Never guessed — the product needs a size set in the admin |
| 409 | SHIPPING_RATE_NOT_CONFIGURED | The destination zone has no rate for a size class present in the cart |

---

### GeoController

#### `GET /api/v1/geo/governorates`
**Auth:** Public
**Summary:** All 27 Egyptian governorates with their shipping terms, for the address form and shipping estimator. Unserved governorates are still returned, with `served: false`, rather than hidden.

**Success response `200`:**
```json
[
  {
    "id": 19, "code": "CAI", "name": "القاهرة", "zoneName": "القاهرة الكبرى",
    "shippingRates": [
      { "sizeClass": "SMALL", "unitCost": "0.00" },
      { "sizeClass": "MEDIUM", "unitCost": "0.00" },
      { "sizeClass": "LARGE", "unitCost": "0.00" }
    ],
    "maxShippingCost": "1500.00", "deliveryDaysMin": 1, "deliveryDaysMax": 3, "served": true
  },
  { "id": 16, "code": "SSI", "name": "جنوب سيناء", "zoneName": null, "shippingRates": [], "maxShippingCost": null, "deliveryDaysMin": null, "deliveryDaysMax": null, "served": false }
]
```
**Currently closed** (`served: false`): **South Sinai (`SSI`), Aswan (`ASW`) and Luxor (`LUX`)**. South Sinai is closed as a whole — the schema has no city level, so Sharm El-Sheikh cannot be closed on its own, and Dahab, Nuweiba, Taba, Ras Sudr and Saint Catherine are closed with it. Closed governorates stay in this list so the address form can show them and say "we don't deliver there"; the client should read `served`, never hard-code the three. `POST /api/v1/shipping/quote`, `POST /api/v1/orders` and `POST`/`PUT /api/v1/me/addresses` all refuse them with `409 GOVERNORATE_NOT_SERVED`. Staff can reopen or close governorates from the admin panel — see `PUT`/`DELETE /api/v1/admin/shipping/governorates/{governorateId}/zone`.
`shippingRates` is the cost of **one unit** of each size class (replaces the single `shippingCost` field, which was removed). The final price for a cart comes from `POST /api/v1/shipping/quote`.

---

### AdminShippingController — `/api/v1/admin/shipping`

#### `GET /api/v1/admin/shipping/zones`
**Summary:** Active shipping zones with their per-size rates, cap, and covered governorates (Arabic names). Plain array, not paginated.

**Success response `200`:**
```json
[
  {
    "zoneId": 1, "code": "GREATER_CAIRO", "nameAr": "القاهرة الكبرى", "nameEn": "Greater Cairo",
    "rates": [
      { "sizeClass": "SMALL", "unitCost": "0.00" },
      { "sizeClass": "MEDIUM", "unitCost": "0.00" },
      { "sizeClass": "LARGE", "unitCost": "0.00" }
    ],
    "maxShippingCost": "1500.00", "codFee": "0.00",
    "deliveryDaysMin": 1, "deliveryDaysMax": 3, "active": true,
    "governorates": ["القاهرة", "الجيزة", "القليوبية"]
  },
  {
    "zoneId": 5, "code": "UPPER_EGYPT", "nameAr": "صعيد مصر", "nameEn": "Upper Egypt",
    "rates": [], "maxShippingCost": null, "codFee": null,
    "deliveryDaysMin": 0, "deliveryDaysMax": 0, "active": true, "governorates": []
  }
]
```
`rates` holds the cost of **one unit** per size class and is empty (and `codFee` `null`, delivery days `0`) when the zone has no active rate yet. `baseCost` and `freeShippingOver` were removed from this response.

---

#### `GET /api/v1/admin/shipping/governorates`
**Summary:** Every governorate, served or closed, with the zone it is in. Unlike `GET /zones` — which only lists governorates that are inside a zone — this includes the closed ones, so the panel can offer to reopen them. Plain array, 27 items, in display order.

**Success response `200`:**
```json
[
  { "id": 1, "code": "CAI", "nameAr": "القاهرة", "nameEn": "Cairo", "zoneId": 1, "zoneCode": "GREATER_CAIRO", "served": true },
  { "id": 24, "code": "ASW", "nameAr": "أسوان", "nameEn": "Aswan", "zoneId": null, "zoneCode": null, "served": false }
]
```
`served` is `true` when the governorate is in an active zone that has rates. A governorate that is closed has `zoneId` and `zoneCode` `null`.

---

#### `PUT /api/v1/admin/shipping/governorates/{governorateId}/zone`
**Summary:** Open a governorate for delivery by putting it in a zone — or move it to a different zone. A governorate belongs to exactly one zone, so the URL is the governorate's, not the zone's, and there is no way to put it in two. Idempotent: assigning it to the zone it is already in changes nothing.

**Request body:**
```json
{ "zoneId": 5 }
```
`zoneId` required. The zone must be active and must have an active rate for **every** size class (`SMALL`, `MEDIUM`, `LARGE`) — otherwise the governorate would look open here and still fail at the customer's checkout.

**Success response `200`:** empty body. Takes effect immediately for quotes, checkout and new addresses.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `zoneId` missing |
| 404 | RESOURCE_NOT_FOUND | `governorateId` or `zoneId` doesn't exist (an inactive zone counts as not found) |
| 409 | SHIPPING_RATE_NOT_CONFIGURED | The zone has no active rate for one or more size classes; the governorate is left as it was |

---

#### `DELETE /api/v1/admin/shipping/governorates/{governorateId}/zone`
**Summary:** Close a governorate for delivery by removing it from its zone. The governorate stays active and stays in `GET /api/v1/geo/governorates` with `served: false`; quote, checkout and saved addresses refuse it with `409 GOVERNORATE_NOT_SERVED`. Idempotent: closing one that is already closed succeeds. Reopen it with the `PUT` above.

An address a customer saved *before* the governorate closed is not deleted; it is simply refused at checkout until the governorate reopens.

**Success response `200`:** empty body.

**Error responses:** `404 RESOURCE_NOT_FOUND` — `governorateId` doesn't exist.

---

#### `PUT /api/v1/admin/shipping/rates`
**Summary:** Set (create or replace) the price of **one size class** in a zone. One row exists per (zone, size class); this replaces that row rather than adding a second one.

**Request body:**
```json
{
  "zoneId": 5, "sizeClass": "MEDIUM", "baseCost": "300.00",
  "codFee": "0.00", "deliveryDaysMin": 2, "deliveryDaysMax": 5
}
```
`zoneId`, `sizeClass` (`SMALL` \| `MEDIUM` \| `LARGE`) and `baseCost` are required. `baseCost` is the cost of **one unit** of that size, `>= 0` (zero means free). `codFee` and `deliveryDaysMin`/`Max` describe the **whole zone**, not one size: when sent they are written to every size row of the zone, and `null` leaves them unchanged. `deliveryDaysMin`/`Max` are `>= 0`.

`maxWeightGrams`, `costPerExtraKg` and `freeShippingOver` were removed from this request — shipping no longer uses weight or a free threshold. The cap is set separately, below.

**Success response `200`:**
```json
{ "id": 14 }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `zoneId`/`sizeClass`/`baseCost` missing, `baseCost` negative, or `deliveryDaysMin > deliveryDaysMax` |
| 400 | INVALID_REQUEST_BODY | `sizeClass` is not one of the three values |
| 404 | RESOURCE_NOT_FOUND | `zoneId` doesn't match any shipping zone |

---

#### `PUT /api/v1/admin/shipping/zones/{zoneId}/max-shipping-cost`
**Summary:** Set or remove a zone's shipping cap — the most one order's shipping can cost in that zone.

**Request body:**
```json
{ "maxShippingCost": "1500.00" }
```
`maxShippingCost >= 0`. `null` removes the cap (shipping is then the plain per-unit total).

**Success response `200`:** empty body.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `maxShippingCost` is negative |
| 404 | RESOURCE_NOT_FOUND | `zoneId` doesn't match any shipping zone |

---

## Custom Requests
Base paths: `/api/v1/custom-requests` (public), `/api/v1/me/custom-requests` (signed-in customer), `/api/v1/admin/custom-requests` (admin)

A customer asks for a different size of a ready-made product, a product made to order, or fully custom work. **A request is not a sale.** It reserves no stock — not even a size request on a product that is in stock — and it has no price until staff quote one and the customer accepts. Converting an accepted request into an order is not built yet.

| `type` | Meaning | Product | Dimensions |
|---|---|---|---|
| `SIZE_VARIANT` | A different size of a product we sell | **Required**, must be a ready-made product on sale | **At least one** of `widthCm` / `heightCm` / `depthCm` |
| `MADE_TO_ORDER` | A product made after the order | Optional | Optional |
| `CUSTOM_WORK` | Fully custom work | Optional | Optional |

**Statuses**

```
NEW ──► CONTACTED ──► QUOTED ──► ACCEPTED ──► COMPLETED   (work done, file closed)
                                           └──► CONVERTED   (not reachable yet)
  └────────┴───────────┴──► REJECTED
```

| From | Staff can set directly | Also |
|---|---|---|
| `NEW` | `CONTACTED`, `REJECTED` | giving a quote makes it `QUOTED` |
| `CONTACTED` | `REJECTED` | giving a quote makes it `QUOTED` |
| `QUOTED` | `ACCEPTED`, `REJECTED` | a quote can be revised |
| `ACCEPTED` | `COMPLETED` | no other move |
| `REJECTED`, `CONVERTED`, `COMPLETED` | nothing — final | |

`QUOTED` is only ever reached by quoting, so a quoted request always has a quote, and **`ACCEPTED` is impossible without one**. `CONVERTED` is refused for now; `convertedOrderId` exists and is always `null`.

The `requestNumber` (`REQ-2026-000001`) is sequential **with no gaps**, per year, and requests are never deleted — a rejected request is `REJECTED`, not removed. It is the number the customer is given, so quote it back to them exactly.

### CustomRequestController — public

#### `POST /api/v1/custom-requests`
**Auth:** Public — no token. If a Bearer token is sent, the request is linked to that account (`customerId`); otherwise it is a guest request.
**Summary:** Submit a custom request. **Limited to 10 per hour per client IP** (`429 RATE_LIMITED` beyond that; see *Rate limits and the client IP* in Conventions).

**Request body:**
```json
{
  "type": "SIZE_VARIANT",
  "productId": 501,
  "contactName": "محمد أحمد",
  "phone": "01012345678",
  "altPhone": null,
  "email": "customer@example.com",
  "governorateId": 1,
  "area": "مدينة نصر",
  "streetAddress": "12 شارع التسعين",
  "widthCm": 120, "heightCm": 80, "depthCm": null,
  "quantity": 2,
  "notes": "أريده أعرض قليلاً"
}
```
Required: `type`, `contactName` (max 150), `phone`, `governorateId`. `phone`/`altPhone` are normalized to E.164 (`+201012345678`). `email` must be well-formed, max 255. `widthCm`/`heightCm`/`depthCm` are centimetres, positive, up to 10000. `quantity` defaults to 1 (1–10000). `notes` up to 1000 characters. `area` ≤ 150, `streetAddress` ≤ 255.

**Success response `201`:**
```json
{
  "id": 77,
  "requestNumber": "REQ-2026-000001",
  "status": "NEW",
  "attachmentToken": "77.1791040000.q3x…",
  "attachmentTokenExpiresAt": "2026-10-03T12:00:00Z",
  "createdAt": "2026-10-02T12:00:00Z"
}
```
`attachmentToken` is **returned once and cannot be recovered**. It is the only proof the caller created this request, and `POST /{id}/attachments` requires it (below). Keep it for as long as the customer might still add photos; it is valid for **24 hours**. It is signed and bound to this one request, so it is useless for any other.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | A required field is missing or too long, a number is out of range, the email is malformed; or for `SIZE_VARIANT`: no `productId`, no dimension at all, or a product that is not ready-made |
| 400 | INVALID_PHONE_FORMAT | `phone` or `altPhone` is not a valid Egyptian mobile number |
| 404 | PRODUCT_NOT_FOUND | `productId` is unknown, a draft or archived — a public caller cannot tell these apart |
| 404 | RESOURCE_NOT_FOUND | `governorateId` doesn't exist. A **closed** governorate is accepted: a request is not a delivery. Staff see `governorateServed: false` on it |
| 429 | RATE_LIMITED | More than 10 requests in an hour from this IP |

---

#### `POST /api/v1/custom-requests/{id}/attachments`
**Auth:** Public, guarded by the request token.
**Summary:** Attach one reference image — e.g. a photo of the part the customer wants changed. Call it once per image. **Limited to 30 attempts per hour per client IP**, failed attempts included.

**Headers:** `X-Request-Token` — the `attachmentToken` from creation. A signed-in customer uploading to **their own** request may omit it.
**Body:** `multipart/form-data`, part `file`.

**Limits** (the same as product images, and they are enforced on the file's real bytes): JPEG, PNG, WebP or AVIF; **up to 5 MB**; **up to 5 images per request**. The file's first bytes must actually be an image of one of those types: a text file, a PDF, a GIF, or HTML renamed to `.png` is refused, whatever `Content-Type` it declares. The stored extension and `contentType` come from the detected type, never from the filename.

Only while the request is `NEW`: once staff have contacted the customer, it stops taking images.

**Success response `201`:**
```json
{ "id": 301, "url": "http://localhost:8081/uploads/custom-requests/2026/10/9f2c….png", "contentType": "image/png", "sizeBytes": 183422, "createdAt": "2026-10-02T12:01:00Z" }
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | FILE_REQUIRED | No `file` part |
| 400 | VALIDATION_FAILED | The file is empty, over 5 MB, not an allowed type, not really an image, or the request already has 5 images (`detail` says which) |
| 404 | CUSTOM_REQUEST_NOT_FOUND | No such request — **and also** a missing, wrong, tampered, expired or other-request token. These are deliberately indistinguishable, so request ids cannot be probed |
| 409 | CUSTOM_REQUEST_CLOSED | The request is no longer `NEW` |
| 429 | RATE_LIMITED | More than 30 attempts in an hour from this IP |

---

### MyCustomRequestController — `/api/v1/me/custom-requests`
**Auth:** signed-in customer (`Authorization: Bearer`).
Only requests whose `customer_id` is the caller. **Never matched by phone number or email; a guest's request never appears; one that is not the caller's is `404 CUSTOM_REQUEST_NOT_FOUND`, the same answer as one that does not exist.** The staff note is never returned.

#### `GET /api/v1/me/custom-requests`
Paginated (`page`, `size`; default 10, max 50), newest first, **not re-sortable**. `PageResponse<MyCustomRequestSummaryResponse>`:
Real body, verbatim from the wire — a `NEW` request with no product, and a `QUOTED` one about a product:
```json
{"content":[{"requestNumber":"REQ-2026-000002","type":"CUSTOM_WORK","status":"NEW","submittedAt":"2026-10-27T16:56:17.0344755Z","canAccept":false,"canReject":false},{"requestNumber":"REQ-2026-000001","type":"SIZE_VARIANT","status":"QUOTED","submittedAt":"2026-10-27T16:56:16.8575901Z","product":{"slug":"custom-req-product-599b5ce9","name":"custom-req-product-599b5ce9"},"quotedAmount":4500.0000,"quotedAt":"2026-10-27T16:56:16.909Z","canAccept":true,"canReject":true}],"page":0,"size":10,"totalElements":2,"totalPages":1,"first":true,"last":true,"empty":false}
```
`product`, `quotedAmount` and `quotedAt` are absent when there is none. **`canAccept` / `canReject` are decided by the server** (`status = QUOTED` with a quote): the client must not derive them from `status`.

#### `GET /api/v1/me/custom-requests/summary`
`{ "awaitingResponse": 2 }` — how many of the caller's requests have a quote waiting for an answer. For a badge. It stays until they answer; it is not "new since your last visit".

#### `GET /api/v1/me/custom-requests/{requestNumber}`
`MyCustomRequestResponse`: the list fields plus `description` (what the customer wrote — **not** `notes`; `notes` is only the name of the field on `POST /custom-requests`), `quantity` (the quote is for **all** units) and `widthCm` / `heightCm` / `depthCm` (each absent when not given). Real body, verbatim:
```json
{"requestNumber":"REQ-2026-000001","type":"SIZE_VARIANT","status":"QUOTED","submittedAt":"2026-10-27T16:56:16.8575901Z","product":{"slug":"custom-req-product-599b5ce9","name":"custom-req-product-599b5ce9"},"description":"أريده أعرض قليلاً","quantity":2,"widthCm":120.00,"heightCm":80.00,"quotedAmount":4500.0000,"quotedAt":"2026-10-27T16:56:16.909Z","canAccept":true,"canReject":true}
```
**Errors:** `404 CUSTOM_REQUEST_NOT_FOUND`.

#### `POST /api/v1/me/custom-requests/{requestNumber}/accept`
**Request body:** `{ "quotedAmount": 4500.00 }` — **required**: the price the customer saw. Staff may revise a quote while it is `QUOTED` and the status does not change, so without this a customer could accept a price they never saw.
**Success `200`:** the request, now `ACCEPTED`. Audited as `CUSTOM_REQUEST_ACCEPTED_BY_CUSTOMER`; the staff note is untouched.
**A repeat of what already happened is a `200`, not a conflict** (the request is already accepted at that price — by the customer, or by staff on the phone); no second audit entry.

| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `quotedAmount` missing or not positive |
| 404 | CUSTOM_REQUEST_NOT_FOUND | Unknown, not the caller's, or a guest's |
| 409 | QUOTE_CHANGED | The quote differs from `quotedAmount` — staff revised it (or it was accepted at another price). Reload and show the new price. Nothing was accepted |
| 409 | QUOTE_ALREADY_ANSWERED | The request was `REJECTED` (by the customer or by staff) |
| 409 | CUSTOM_REQUEST_QUOTE_REQUIRED | Not quoted yet (`NEW` / `CONTACTED`) |

#### `POST /api/v1/me/custom-requests/{requestNumber}/reject`
No body. There is no reason field: the only note field is internal. **Success `200`:** the request, now `REJECTED`; audited as `CUSTOM_REQUEST_REJECTED_BY_CUSTOMER`. Rejecting a rejected request is a `200`.

| Status | Code | When |
|---|---|---|
| 404 | CUSTOM_REQUEST_NOT_FOUND | As above |
| 409 | QUOTE_ALREADY_ANSWERED | The request was already accepted (by the customer or by staff) |
| 409 | CUSTOM_REQUEST_QUOTE_REQUIRED | Not quoted yet |

**The race:** accepting and rejecting take the same row lock the admin endpoints take. The first writer wins; the other gets `QUOTE_ALREADY_ANSWERED`, never a 500. Acceptance by phone, recorded by staff (`PATCH /admin/custom-requests/{id}/status`), is unchanged.

---

### AdminCustomRequestController — `/api/v1/admin/custom-requests`
All admin-only. Changes are audited: see *Audit Log*.

#### `GET /api/v1/admin/custom-requests`
**Summary:** Paged list, newest first.

**Query params** (all optional, they compose):
| Name | Type | Meaning |
|---|---|---|
| `status` | enum | `NEW` \| `CONTACTED` \| `QUOTED` \| `ACCEPTED` \| `REJECTED` \| `CONVERTED` \| `COMPLETED` |
| `type` | enum | `SIZE_VARIANT` \| `MADE_TO_ORDER` \| `CUSTOM_WORK` |
| `governorateId` | long | |
| `q` | string | A **phone number** in any form (`01012345678`, `+201012345678`, `201012345678`) matches it exactly; any other text matches the contact name or request number, case-insensitively, as a substring. `%` and `_` are plain characters |
| `from` / `to` | date `YYYY-MM-DD` | Created on or after / on or before that day, **inclusive**, in Cairo time |
| `page` / `size` / `sort` | | `size` default 20; default sort `createdAt,desc` |

An unknown `status` or `type` is `400 VALIDATION_FAILED`.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 77, "requestNumber": "REQ-2026-000001", "type": "SIZE_VARIANT", "status": "QUOTED",
      "contactName": "محمد أحمد", "phone": "01012345678", "governorateName": "القاهرة",
      "quantity": 2, "quotedAmount": 4500.5000, "attachmentCount": 3,
      "createdAt": "2026-10-02T12:00:00Z", "updatedAt": "2026-10-02T15:10:00Z"
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1, "first": true, "last": true, "empty": false
}
```
`phone` is in local format, for display.

---

#### `GET /api/v1/admin/custom-requests/{id}`
**Summary:** One request with everything, including its images.

**Success response `200`:**
```json
{
  "id": 77, "requestNumber": "REQ-2026-000001", "type": "SIZE_VARIANT", "status": "QUOTED",
  "product": { "id": 501, "slug": "classic-wallpaper", "name": "ورق حائط كلاسيك", "fulfillmentType": "READY_MADE" },
  "customerId": null,
  "contactName": "محمد أحمد", "phone": "01012345678", "altPhone": null, "email": "customer@example.com",
  "governorateId": 1, "governorateName": "القاهرة", "governorateServed": true, "area": "مدينة نصر", "streetAddress": "12 شارع التسعين",
  "widthCm": 120.00, "heightCm": 80.00, "depthCm": null, "quantity": 2,
  "notes": "أريده أعرض قليلاً",
  "attachments": [ { "id": 301, "url": "http://localhost:8081/uploads/custom-requests/2026/10/9f2c….png", "contentType": "image/png", "sizeBytes": 183422, "createdAt": "2026-10-02T12:01:00Z" } ],
  "quotedAmount": 4500.5000, "adminNote": "شامل التركيب", "convertedOrderId": null,
  "createdAt": "2026-10-02T12:00:00Z", "updatedAt": "2026-10-02T15:10:00Z"
}
```
`product` is `null` when the request is not about a product; `customerId` is `null` for a guest. **`governorateServed` is `false` when we do not deliver to that governorate right now** — a request from a closed governorate is accepted (a request is not a delivery), but it is the signal for staff to check that the work can be delivered *before* quoting it. It is worked out on every read, not stored, so it turns `true` again if the governorate reopens, and it is on every response that returns a request (`GET`, `PATCH status`, `PATCH quote`). The list rows do not carry it. `adminNote` is only the **latest** note and `quotedAmount` only the **latest** quote — earlier ones are in the audit log.

**Error responses:** `404 CUSTOM_REQUEST_NOT_FOUND`.

---

#### `PATCH /api/v1/admin/custom-requests/{id}/status`
**Summary:** Move a request along its statuses. Audited (`CUSTOM_REQUEST_STATUS_CHANGED`).

**Request body:**
```json
{ "status": "CONTACTED", "note": "اتصلنا بالعميل" }
```
`status` required. Settable here: `CONTACTED`, `ACCEPTED`, `REJECTED` — see the table above. `note` (max 1000) becomes the request's latest `adminNote` and the audit entry's reason; **it is required for `REJECTED`**.

**Success response `200`:** the updated request (same shape as `GET /{id}`).

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `status` missing; or `REJECTED` without a note |
| 400 | INVALID_REQUEST_BODY | `status` is not one of the seven values |
| 404 | CUSTOM_REQUEST_NOT_FOUND | |
| 409 | CUSTOM_REQUEST_QUOTE_REQUIRED | `ACCEPTED` from `NEW` or `CONTACTED`: quote it first |
| 409 | INVALID_STATUS_TRANSITION | Anything else the table does not allow: setting `QUOTED` (quote instead), setting `CONVERTED` (not available yet), repeating the current status, setting `COMPLETED` from anything but `ACCEPTED`, or leaving `REJECTED` / `CONVERTED` / `COMPLETED` |

---

#### `PATCH /api/v1/admin/custom-requests/{id}/quote`
**Summary:** Give or change the quote. Audited (`CUSTOM_REQUEST_QUOTED`, old and new amount).

**Request body:**
```json
{ "amount": 4500.50, "note": "شامل التركيب" }
```
`amount` required: the **tax-inclusive total for the whole request, all units** — what the customer would pay. Greater than zero, at most 100,000,000, rounded to four decimals. `note` is optional; when sent it replaces the latest `adminNote`.

From `NEW` or `CONTACTED` this also moves the request to `QUOTED`. While `QUOTED` it can be revised as often as needed. Once the customer has accepted, or the request is rejected, it can no longer be quoted.

**Success response `200`:** the updated request.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `amount` missing, zero, negative or implausibly large |
| 404 | CUSTOM_REQUEST_NOT_FOUND | |
| 409 | INVALID_STATUS_TRANSITION | The request is `ACCEPTED`, `REJECTED`, `CONVERTED` or `COMPLETED` |

---

## Portfolio
Base paths: `/api/v1/portfolio` (public), `/api/v1/admin/portfolio` (admin)

Finished custom work shown on the storefront. **A separate entity, not products of type `CUSTOM_WORK`:** a portfolio piece has no price, no variants and no stock, and putting it in the product table would distort catalogue reports, the dashboard and stock turnover. It never appears in the catalogue, the cart or any stock figure.

**Lifecycle** — two independent flags, and the rule between them:

| State | `published` | `archivedAt` | Public sees it |
|---|---|---|---|
| Draft (new items start here) | `false` | `null` | no |
| Live | `true` | `null` | yes |
| Archived | `false` (forced) | set | no |

- **Archive, never delete** (`DELETE`): sets `archivedAt` and forces `published: false`. The row **and its image files** are kept. Repeating it changes nothing.
- **Restore** (`PATCH .../restore`): clears `archivedAt`. The item comes back as a **draft**, never straight to live — going live again is a deliberate `publish`.
- An **archived item cannot be published** (`409 PORTFOLIO_ITEM_ARCHIVED`) and takes **no image changes** until it is restored. The database also refuses an item that is both archived and published.
- **Every state change is audited** (`PORTFOLIO_STATUS_CHANGED`, who and `DRAFT`/`LIVE`/`ARCHIVED` before and after — see *Audit Log*); calls that change nothing record nothing.
- The **slug is unique across archived items too**: a link already shared on WhatsApp or Facebook never starts showing a different piece, and a new item with the same title cannot take an archived item's slug.

**Slug.** `slug` is the public URL segment: `/portfolio/iron-gate-3` (Latin letters, digits, dashes — max 150). On create it is **generated from the Arabic title** (`titleAr`, falling back to `titleEn`) by the same transliteration product slugs use, with `-2`, `-3` … when the generated one is taken. An admin may send `slug` instead: it is normalised the same way, and **an explicit slug that is already taken is `409 SLUG_ALREADY_EXISTS`** (it is not silently renamed). If no Latin slug can be derived from the title and none is sent, the call fails `400 VALIDATION_FAILED`. Changing a slug later (`PUT` with a different `slug`) **breaks links already shared — there is no redirect**. Editing the title does not change the slug.

**Images** follow the product-image rules exactly, through the same storage service: JPEG, PNG, WebP or AVIF, up to 5 MB, **identified by their real bytes**. The client filename and `Content-Type` are never trusted, and the stored extension comes from the detected type (a PNG uploaded as `page.html` is stored as `.png`; HTML sent as `image/png` is refused). At most **20 images per item**; the first uploaded is the main image; exactly one is main at any time.

---

### PortfolioController — public

#### `GET /api/v1/portfolio`
**Auth:** Public — no token.
**Summary:** Published, non-archived items, paginated. Order is fixed: `displayOrder` ascending, then `completedAt` newest first (undated last), then newest id. The `sort` parameter is ignored. Titles follow `Accept-Language` (`ar` default; `en` falls back to Arabic when the item has no English title).

**Query params:** `categoryId` (optional), `page` (default 0), `size` (default 12, max 50).

**Success response `200`:** `PageResponse<PortfolioSummaryResponse>`
```json
{
  "content": [
    {
      "id": 14, "slug": "bwaba-hdyd-mshghwl", "title": "بوابة حديد مشغول",
      "imageUrl": "https://cdn.velora.com/uploads/portfolio/2026/10/3f2a9c.jpg", "imageAlt": "بوابة حديد مشغول",
      "categorySlug": "gates", "categoryName": "بوابات", "completedAt": "2026-09-14"
    }
  ],
  "page": 0, "size": 12, "totalElements": 1, "totalPages": 1, "first": true, "last": true, "empty": false
}
```
`imageUrl`/`imageAlt` are the main image (`null` when the item has none). `categorySlug`/`categoryName`/`completedAt` may be `null`.

---

#### `GET /api/v1/portfolio/categories`
**Auth:** Public — no token.
**Summary:** The portfolio's own categories for its filter: `PORTFOLIO`-scope, active, **flat** (one level is what the business needs; it becomes a tree if they ever nest), in `displayOrder`. Product categories never appear here. Names follow `Accept-Language`.

**Success response `200`:**
```json
[
  { "id": 31, "slug": "doors", "name": "أبواب", "imageUrl": null, "displayOrder": 0 },
  { "id": 32, "slug": "stairs", "name": "سلالم", "imageUrl": "https://cdn.velora.com/uploads/categories/2026/10/a1b2.jpg", "displayOrder": 1 }
]
```
Pass an `id` as `categoryId` to `GET /api/v1/portfolio`. An item **with no category** is listed by the unfiltered `GET /api/v1/portfolio` and by none of these filters. **`categories` is a reserved slug:** no portfolio item can have it, because `/portfolio/categories` is this list and an item with that slug could never be opened. Create/update with it fails with `400 SLUG_RESERVED` and a message saying why; a slug *generated* from a title that comes out as `categories` takes the next suffix (`categories-2`) like a taken one. Any fixed path added under `/portfolio` later is added to the reserved set (a test fails until it is).

---

#### `GET /api/v1/portfolio/{slug}`
**Auth:** Public — no token.
**Summary:** One item with all its images, in display order.

**Success response `200`:**
```json
{
  "id": 14, "slug": "bwaba-hdyd-mshghwl", "title": "بوابة حديد مشغول",
  "description": "بوابة حديد مشغول يدويًا بتصميم مفرغ.",
  "categorySlug": "gates", "categoryName": "بوابات", "completedAt": "2026-09-14",
  "images": [
    { "url": "https://cdn.velora.com/uploads/portfolio/2026/10/3f2a9c.jpg", "alt": "واجهة البوابة", "main": true, "displayOrder": 0 }
  ]
}
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 404 | PORTFOLIO_ITEM_NOT_FOUND | Unknown slug, **or** the item is unpublished, **or** archived — one answer for all three, so the public cannot tell a draft from a typo |

---

### AdminPortfolioController
All routes require `ROLE_ADMIN` (`403` otherwise).

#### `GET /api/v1/admin/portfolio`
**Summary:** All items including drafts, ordered by `displayOrder` then newest. **Archived items are left out unless `includeArchived=true`.**

**Query params:** `includeArchived` (default `false`), `categoryId`, `page`, `size` (default 20, max 100).

**Success response `200`:** `PageResponse<PortfolioAdminResponse>`.

#### `GET /api/v1/admin/portfolio/{id}`
**Summary:** One item, archived or not. **Success response `200`:** `PortfolioAdminResponse`. **Errors:** `404 PORTFOLIO_ITEM_NOT_FOUND`.

```json
{
  "id": 14, "slug": "bwaba-hdyd-mshghwl",
  "titleAr": "بوابة حديد مشغول", "titleEn": "Wrought iron gate",
  "descriptionAr": "…", "descriptionEn": "…",
  "categoryId": 31, "categoryName": "بوابات", "completedAt": "2026-09-14", "displayOrder": 0,
  "published": true, "archivedAt": null,
  "images": [
    { "id": 77, "key": "portfolio/2026/10/3f2a9c.jpg", "url": "https://cdn.velora.com/uploads/portfolio/2026/10/3f2a9c.jpg",
      "altTextAr": "واجهة البوابة", "altTextEn": null, "main": true, "displayOrder": 0 }
  ],
  "createdAt": "2026-10-03T09:00:00Z", "updatedAt": "2026-10-03T09:10:00Z"
}
```

---

#### `POST /api/v1/admin/portfolio`
**Summary:** Create an item. It starts **unpublished** (a draft); add images, then publish.

**Request body:**
```json
{
  "slug": null,
  "titleAr": "بوابة حديد مشغول", "titleEn": "Wrought iron gate",
  "descriptionAr": "…", "descriptionEn": "…",
  "categoryId": 31, "completedAt": "2026-09-14", "displayOrder": 0
}
```
`titleAr` required (max 255). Everything else optional; `displayOrder` defaults to `0` (lower shows first); `categoryId` must exist.

**Success response `201`:** `PortfolioAdminResponse`, `published: false`.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `titleAr` missing/blank, or no Latin slug derivable and none given |
| 404 | CATEGORY_NOT_FOUND | `categoryId` does not exist |
| 409 | SLUG_ALREADY_EXISTS | An explicit `slug` is already used (including by an archived item) |

---

#### `PUT /api/v1/admin/portfolio/{id}`
**Summary:** Replace an item's content. **Send the whole form back:** `titleEn`, `descriptionAr`, `descriptionEn`, `categoryId` and `completedAt` are **cleared when omitted**. `slug` and `displayOrder` are kept when omitted. Does not change `published` or `archivedAt` and works on an archived item too.

**Request body:** same fields as create. **Success response `200`:** `PortfolioAdminResponse`.
**Errors:** `400 VALIDATION_FAILED`, `404 PORTFOLIO_ITEM_NOT_FOUND`, `404 CATEGORY_NOT_FOUND`, `400 CATEGORY_SCOPE_MISMATCH` (`categoryId` is a `PRODUCT` category — a portfolio item goes in a `PORTFOLIO` one; same on create and update), `400 SLUG_RESERVED` (`slug` is `categories`, which is a fixed path under `/portfolio`), `409 SLUG_ALREADY_EXISTS` (a different `slug` that another item uses).

> `categoryId` is optional and `null` is valid: an item with no category stays valid, listed and editable. `PUT` is full-replace, so re-saving an item that still points at a product category fails with `CATEGORY_SCOPE_MISMATCH` until it is moved to a `PORTFOLIO` category (or to none).

---

#### `PATCH /api/v1/admin/portfolio/{id}/publish`
**Summary:** Show or hide an item. **Explicit state, not a toggle** — sending the same body twice leaves the same state.

**Request body:** `{ "published": true }` (required boolean).
**Success response `200`:** `PortfolioAdminResponse`.
**Errors:** `400 VALIDATION_FAILED` (`published` missing), `404 PORTFOLIO_ITEM_NOT_FOUND`, `409 PORTFOLIO_ITEM_ARCHIVED` (publishing an archived item; hiding one is always fine).

---

#### `DELETE /api/v1/admin/portfolio/{id}`
**Summary:** **Archive** (not delete). Hides the item everywhere public and forces `published: false`; the row and image files stay. Idempotent.

**Success response `200`:** `PortfolioAdminResponse` with `archivedAt` set. **Errors:** `404 PORTFOLIO_ITEM_NOT_FOUND`.

---

#### `PATCH /api/v1/admin/portfolio/{id}/restore`
**Summary:** Bring an archived item back **as an unpublished draft**. Idempotent on an item that is not archived.

**Success response `200`:** `PortfolioAdminResponse` with `archivedAt: null`, `published: false`. **Errors:** `404 PORTFOLIO_ITEM_NOT_FOUND`.

---

#### `GET /api/v1/admin/portfolio/{id}/images`
**Summary:** The item's images in display order. **Success response `200`:** array of image objects (as in `PortfolioAdminResponse.images`). **Errors:** `404 PORTFOLIO_ITEM_NOT_FOUND`.

#### `POST /api/v1/admin/portfolio/{id}/images`
**Summary:** Upload an image. `multipart/form-data`, part name `file`. See *Images* above for the rules.

**Success response `201`:** one image object.

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | No file, empty file, over 5 MB, the bytes are not a JPEG/PNG/WebP/AVIF image (whatever the filename or `Content-Type` say), or the item already has 20 images |
| 404 | PORTFOLIO_ITEM_NOT_FOUND | |
| 409 | PORTFOLIO_ITEM_ARCHIVED | Restore the item first |

#### `PATCH /api/v1/admin/portfolio/{id}/images/{imageId}`
**Summary:** Update image metadata. Omitted fields are unchanged.

**Request body:** `{ "altTextAr": "…", "altTextEn": "…", "main": true, "displayOrder": 0 }` — `main: true` makes this the main image and unsets the previous one; `false` is ignored (there is always one main image).
**Success response `200`:** one image object.
**Errors:** `404 PORTFOLIO_ITEM_NOT_FOUND`, `404 RESOURCE_NOT_FOUND` (the image is not on this item — one answer whether it does not exist or belongs to another item), `409 PORTFOLIO_ITEM_ARCHIVED`.

#### `DELETE /api/v1/admin/portfolio/{id}/images/{imageId}`
**Summary:** Delete one image **and its file**. If it was the main image, the first remaining one becomes main.

**Success response `204`.** **Errors:** `404 PORTFOLIO_ITEM_NOT_FOUND`, `404 RESOURCE_NOT_FOUND`, `409 PORTFOLIO_ITEM_ARCHIVED`.

---

## Dashboard
Base path: `/api/v1/admin/dashboard`

### `GET /api/v1/admin/dashboard`
**Summary:** Single-call store overview — sales, COD position, action queues, stale orders, low stock, top products, delivery health, customer/catalog stats, and a prioritized alert list.

**Success response `200`:**
```json
{
  "sales": { "revenueToday": "4250.0000", "ordersToday": 3, "revenueThisWeek": "31200.0000", "ordersThisWeek": 22, "revenueThisMonth": "118400.0000", "ordersThisMonth": 87, "averageOrderValue": "1360.92" },
  "codPosition": { "orderCount": 14, "amount": "19850.0000", "oldestDays": 9 },
  "actionQueues": [ { "status": "PENDING", "label": "بانتظار التأكيد", "count": 5 }, { "status": "CONFIRMED", "label": "مؤكد — جاهز للتجهيز", "count": 8 } ],
  "staleOrders": [ { "orderId": 1042, "orderNumber": "VLR-260810-1042", "status": "PENDING", "statusLabel": "بانتظار التأكيد", "customerName": "Mona Adel", "grandTotal": "2450.0000", "hoursWaiting": 31 } ],
  "lowStock": [ { "variantId": 501, "sku": "WATCH-BLK-42", "productName": "ساعة فيلورا الكلاسيكية", "qtyOnHand": 3, "qtyReserved": 3, "available": 0, "minStockLevel": 5 } ],
  "stuckReservations": 2,
  "topProducts": [ { "sku": "PERF-OUD-100", "productName": "عطر العود الفاخر", "unitsSold": 34, "revenue": "40800.0000" } ],
  "deliveryHealth": { "delivered": 61, "failed": 4, "refused": 6, "returnedToSeller": 2, "cancelled": 5, "successRatePercent": "87.5" },
  "customers": { "total": 2140, "newThisMonth": 76, "guestOrdersThisMonth": 12, "repeatCustomers": 340 },
  "catalog": { "activeProducts": 128, "draftProducts": 6, "activeVariants": 402, "outOfStockVariants": 9 },
  "alerts": [
    { "severity": "HIGH", "category": "STOCK", "message": "1 منتج نفد من المخزون ولا يظهر للعملاء — راجع التوريد", "actionPath": "/admin/inventory/low-stock" },
    { "severity": "HIGH", "category": "PAYMENT", "message": "مبلغ 19850.0000 ج.م لم يورّده الكوريير، وأقدم طلب مضى عليه 9 يوم — طالب بالتسوية", "actionPath": "/admin/orders?paymentStatus=PENDING" }
  ],
  "generatedAt": "2026-08-12T10:04:11Z"
}
```
`actionQueues` lists orders by status, **including `AWAITING_SCHEDULE`** ("بانتظار تحديد الموعد"), so orders waiting for a delivery date are visible rather than falling off the screen.

`staleOrders` ("nothing has moved for 24 hours") covers the statuses before shipping: `PENDING`, `CONFIRMED`, `AWAITING_SCHEDULE` and `PROCESSING`. **An order whose `scheduledDeliveryAt` is still ahead is not stale, in any of them** — it is waiting for that date, not stuck, and flagging it would be a false alarm, which teaches people to ignore every alert on this screen, the real ones included. It counts again as soon as the date has passed without the order having moved: then it is late, which is what this list is for. An order with no appointment (including one in `AWAITING_SCHEDULE`, where the wait is on staff who have not agreed a date) follows the plain rule. Rescheduling into the future takes a late order off the list.

`sales` is revenue booked (placed, non-cancelled orders), not cash in hand. `codPosition.amount` is money the courier is still holding on delivered-but-unpaid COD orders. `alerts` is severity-ordered (`HIGH` > `MEDIUM` > `LOW`).

**Error responses:** none beyond the global conventions.

---

## Audit Log
Base path: `/api/v1/admin/audit`

Records staff-initiated changes (price edits, stock adjustments, publish/archive, shipping price and cap changes, opening/closing governorates, invoice cancellations, payment adjustments, permission changes, store-profile changes). Order status/fulfilment history is **not** here — it lives on the order's own timeline.

**Shipping events.** These are commercial decisions — they change what customers pay and which orders can be accepted at all — so each one answers "who did this, and what was it before?". Entries are written only when something actually changed: repeating a call, or closing a governorate that is already closed, records nothing, and a refused call records nothing. `oldValue`/`newValue` hold the before and after.

| `action` | Caused by | `entityType` / `entityLabel` | `oldValue` → `newValue` |
|---|---|---|---|
| `GOVERNORATE_SERVICE_CHANGED` | `PUT` / `DELETE /admin/shipping/governorates/{id}/zone` | `GOVERNORATE` / `Aswan (ASW)` | zone code or `CLOSED`, e.g. `CLOSED` → `UPPER_EGYPT` (opened), `UPPER_EGYPT` → `CLOSED` (closed), `CANAL` → `DELTA` (moved) |
| `SHIPPING_RATE_CHANGED` | `PUT /admin/shipping/rates`, price changed | `SHIPPING_RATE` / `DELTA / MEDIUM` | unit cost, e.g. `200.0000` → `210.0000` (`oldValue` is empty for a size priced for the first time) |
| `SHIPPING_RATE_CHANGED` | `PUT /admin/shipping/rates`, COD fee or delivery days changed (they apply to the whole zone) | `SHIPPING_ZONE` / `DELTA terms` | `codFee=0.0000, deliveryDays=2-4` → `codFee=5.0000, deliveryDays=3-6` |
| `SHIPPING_RATE_CHANGED` | `PUT /admin/shipping/zones/{id}/max-shipping-cost` | `SHIPPING_ZONE` / `DELTA cap` | cap, or `none` when there is no cap, e.g. `1500.0000` → `none` |
| `PORTFOLIO_STATUS_CHANGED` | `PATCH /admin/portfolio/{id}/publish`, `DELETE /admin/portfolio/{id}` (archive), `PATCH /admin/portfolio/{id}/restore` | `PORTFOLIO_ITEM` / the item slug | the state, `DRAFT`, `LIVE` or `ARCHIVED`, e.g. `DRAFT` → `LIVE` (published), `LIVE` → `ARCHIVED`, `ARCHIVED` → `DRAFT` (restored). A call that changes nothing (publishing a live item, archiving an archived one) records nothing |

Amounts are stored to four decimals. `entityId` is the governorate id, the rate id, or the zone id respectively, so `GET /api/v1/admin/audit/GOVERNORATE/{governorateId}` returns everything that ever happened to one governorate — "who closed Aswan?". `actorName` is the staff member's name at the time. Filter all governorate events with `GET /api/v1/admin/audit?action=GOVERNORATE_SERVICE_CHANGED`.

**Custom request events** — who contacted, quoted, accepted or rejected a customer. Same rules: only real changes are recorded, and the request keeps just the latest note and quote, so the audit log is the history.

| `action` | Caused by | `entityType` / `entityLabel` | `oldValue` → `newValue`, `reason` |
|---|---|---|---|
| `CUSTOM_REQUEST_STATUS_CHANGED` | `PATCH /admin/custom-requests/{id}/status`, and the move to `QUOTED` when a request is first quoted | `CUSTOM_REQUEST` / `REQ-2026-000001` | status → status, e.g. `NEW` → `CONTACTED`. `reason` is the staff note |
| `CUSTOM_REQUEST_QUOTED` | `PATCH /admin/custom-requests/{id}/quote`, when the amount changed | `CUSTOM_REQUEST` / `REQ-2026-000001` | amount → amount at four decimals, e.g. `4000.0000` → `5500.0000` (`oldValue` is empty for the first quote). `reason` is the note sent with the quote |
| `CUSTOM_REQUEST_ACCEPTED_BY_CUSTOMER` | `POST /me/custom-requests/{n}/accept` — **the customer, not staff** | `CUSTOM_REQUEST` / `REQ-2026-000001` | `QUOTED` → `ACCEPTED`; `reason` is `Accepted at <amount>`; `actorKind` is `CUSTOMER` |
| `CUSTOM_REQUEST_REJECTED_BY_CUSTOMER` | `POST /me/custom-requests/{n}/reject` — **the customer, not staff** | `CUSTOM_REQUEST` / `REQ-2026-000001` | `QUOTED` → `REJECTED`; no `reason`; `actorKind` is `CUSTOMER` |

**Order events** — a delivery appointment is a commitment made to the customer, and the order keeps only the latest one, so the audit log is the history of what was promised and when it moved. Same rules: only real changes are recorded (setting the same date again records nothing), and a refused call records nothing.

| `action` | Caused by | `entityType` / `entityLabel` | `oldValue` → `newValue`, `reason` |
|---|---|---|---|
| `ORDER_DELIVERY_SCHEDULED` | `PATCH /admin/orders/{id}/schedule`, when the appointment changed | `ORDER` / the order number, e.g. `VLR-260812-9042` | ISO-8601 in Cairo time, e.g. `2026-10-12T10:00:00+03:00` → `2026-10-14T16:00:00+03:00`. `oldValue` is empty for the first appointment. `reason` is the staff note |

`entityId` is the order id, so `GET /api/v1/admin/audit/ORDER/{orderId}` lists every appointment an order ever had. Status moves are not here: they are on the order's own `timeline`.

### `GET /api/v1/admin/audit`
**Summary:** Paginated audit entries, newest first; optionally filter by action or actor.

**Query params:** `action` (one of the `AuditAction` enum values, case-insensitive), `actorId` (ignored if `action` is set), `page`/`size` (default 50)/`sort`.

**Success response `200`:**
```json
{
  "content": [
    {
      "id": 9931, "action": "PRICE_CHANGED", "entityType": "PRODUCT_VARIANT", "entityId": "501", "entityLabel": "WATCH-BLK-42",
      "oldValue": "3200.0000", "newValue": "2950.0000", "reason": "خصم موسمي",
      "actorId": 7, "actorName": "Youssef Nabil", "actorKind": "STAFF", "createdAt": "2026-08-11T14:22:03Z"
    }
  ],
  "page": 0, "size": 50, "totalElements": 412, "totalPages": 9, "first": true, "last": false, "empty": false
}
```
**`actorKind`** — `STAFF`, `CUSTOMER` or `SYSTEM` (no person). `actorName` alone cannot tell a customer from a member of staff, and since customers can now accept or reject their own custom-request quotes (`CUSTOM_REQUEST_ACCEPTED_BY_CUSTOMER` / `CUSTOM_REQUEST_REJECTED_BY_CUSTOMER`), a screen that renders "<actorName> accepted the quote" must show `actorKind` with it, or it presents the customer's decision as a staff action. Derived from the action, not stored: no migration, old rows read correctly.

**Error responses:** `400 INVALID_PARAMETER` for an unknown `action` value; the `detail` lists the valid values.

---

### `GET /api/v1/admin/audit/{entityType}/{entityId}`
**Summary:** Full change history for one entity — e.g. every price change a variant ever had.

**Path params:** `entityType` (upper-cased before lookup, e.g. `PRODUCT_VARIANT`), `entityId` (the entity's id as text).

**Query params:** `page`/`size` (default 50)/`sort`.

**Success response `200`:** same envelope as above, filtered to the one entity.

---

## Export
Base path: `/api/v1/admin/exports`

Both endpoints return a downloadable file, not JSON.

**Shared query params (`OrderExportFilter`):** `dateFrom`/`dateTo` (`yyyy-MM-dd`, inclusive), `fulfillmentStatus`, `paymentStatus`, `governorateId`, `excludeCancelled` (default `true`).

### `GET /api/v1/admin/exports/orders/accounting`
**Summary:** Accounting archive as `.xlsx` — one row per order plus a totals row (customer, governorate, subtotal, discount, shipping, assembly, COD fee, grand total, tax, net). Columns in order: ... الإجمالي الفرعي، الخصم، الشحن، **التركيب**، **رسوم الدفع عند الاستلام**، الإجمالي، منه ضريبة، الصافي ...; the totals row sums the same columns.) RTL sheet, real numbers. Capped at 5,000 rows; cancelled orders excluded by default.

**Success response `200`:** binary `.xlsx`. `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`; `Content-Disposition: attachment; filename="velora-orders-<dateFrom>_<dateTo>.xlsx"` (or `velora-orders-<today>.xlsx`).

**Error responses:** `404 RESOURCE_NOT_FOUND` — no orders match the given filters.

---

### `GET /api/v1/admin/exports/orders/picking-list`
**Summary:** Picking/shipping list as a print-ready PDF, grouped by order — customer, phone, full address, landmark, line items with tick boxes, and the amount the courier must collect. Defaults `fulfillmentStatus` to `CONFIRMED` when omitted. COD-collect amount is printed only for unpaid COD orders. Capped at 300 orders.

**Success response `200`:** binary PDF. `Content-Type: application/pdf`; `Content-Disposition: attachment; filename="velora-picking-<dateFrom>_<dateTo>.pdf"`. Unlike the accounting export, an empty match set still renders a valid empty PDF rather than 404.

**Error responses:** `500 INTERNAL_ERROR` — template/PDF rendering failure.

---

## Store Profile
Base path: `/api/v1/admin/settings/store-profile`

The seller's legal identity, printed on every invoice. Single row; changes only affect invoices issued from now on — already-issued invoices keep their originally printed details.

### `GET /api/v1/admin/settings/store-profile`
**Summary:** Current seller details plus a list of fields still empty (and therefore omitted from invoices).

**Success response `200`:**
```json
{
  "legalName": "VELORA", "legalNameEn": "Velora Trading LLC", "address": "القاهرة، مصر",
  "phone": "01090386165", "email": "billing@velora.com", "taxNumber": null, "commercialRegister": null,
  "website": "https://velora.com", "invoiceFooterNote": "شكراً لتسوقكم من فيلورا",
  "missingFields": ["taxNumber", "commercialRegister"]
}
```

---

### `PUT /api/v1/admin/settings/store-profile`
**Summary:** Update the seller details used on future invoices. Leave `taxNumber` empty until the store is tax-registered.

**Request body:**
```json
{
  "legalName": "VELORA", "legalNameEn": "Velora Trading LLC", "address": "القاهرة، مصر",
  "phone": "01090386165", "email": "billing@velora.com", "taxNumber": "123-456-789",
  "commercialRegister": "45789", "website": "https://velora.com", "invoiceFooterNote": "شكراً لتسوقكم من فيلورا"
}
```
`legalName`: required, max 200. `taxNumber`: optional, must be empty or `NNN-NNN-NNN`. `email`: valid email if present. All other fields optional with max-length constraints.

**Success response `200`:** same shape as `GET`, reflecting the saved values.

**Error responses:** `400 VALIDATION_FAILED` — `legalName` blank, `taxNumber` malformed, `email` malformed, or a field over its max length.

---

## Remittance (COD Settlement)
Base path: `/api/v1/admin/remittances`

Reconciles cash-on-delivery cash the courier is holding against what actually gets handed back. A COD order reaches `DELIVERED` while the money is still with the courier; a remittance batch closes that gap by marking the covered orders `PAID` and recording any shortfall.

### `GET /api/v1/admin/remittances/outstanding`
**Summary:** Delivered COD orders not yet settled, oldest first.

**Success response `200`:**
```json
{
  "orderCount": 2, "totalAmount": "5400.0000",
  "orders": [
    { "orderId": 990, "orderNumber": "VLR-260801-0990", "customerName": "Karim Fathy", "governorate": "الجيزة", "amount": "2450.0000", "deliveredAt": "2026-08-03T09:15:00Z", "daysWaiting": 9 },
    { "orderId": 1001, "orderNumber": "VLR-260802-1001", "customerName": "Hana Samir", "governorate": "القاهرة", "amount": "2950.0000", "deliveredAt": "2026-08-05T12:40:00Z", "daysWaiting": 7 }
  ]
}
```

---

### `POST /api/v1/admin/remittances`
**Summary:** Record a settlement batch — marks the covered orders `PAID` and captures the actual amount received (which may fall short of expected).

**Request body:**
```json
{
  "courierName": "بوسطة", "courierReference": "BATCH-2026-08-11", "settlementDate": "2026-08-11",
  "orderIds": [990, 1001], "receivedAmount": "5000.00", "note": "طلب VLR-260802-1001 مرتجع جزئياً"
}
```
`courierName`: required, max 150. `orderIds`: required, at least one. `receivedAmount`: required, `>= 0`. `note`: required whenever `receivedAmount` differs from the sum of the covered orders' totals.

**Success response `201`:**
```json
{
  "id": 44, "reference": "REM-2026-0044", "courierName": "بوسطة", "courierReference": "BATCH-2026-08-11",
  "settlementDate": "2026-08-11", "status": "SHORT", "expectedAmount": "5400.0000", "receivedAmount": "5000.0000",
  "difference": "-400.0000", "orderCount": 2, "note": "طلب VLR-260802-1001 مرتجع جزئياً",
  "orders": [
    { "orderId": 990, "orderNumber": "VLR-260801-0990", "amount": "2450.0000" },
    { "orderId": 1001, "orderNumber": "VLR-260802-1001", "amount": "2950.0000" }
  ],
  "createdAt": "2026-08-11T18:02:44Z"
}
```

**Error responses:**
| Status | Code | When |
|---|---|---|
| 400 | VALIDATION_FAILED | `orderIds` empty/missing, `courierName` blank, `receivedAmount` missing/negative, or the batch total mismatches `receivedAmount` with no `note`, or an order in `orderIds` is not `COD`/not `DELIVERED`/already settled |
| 404 | ORDER_NOT_FOUND | An id in `orderIds` doesn't exist |

---

### `GET /api/v1/admin/remittances`
**Summary:** Past settlements, newest settlement-date first.

**Query params:** `page`/`size` (default 20)/`sort`.

**Success response `200`:** `PageResponse` of the remittance shape above.

---

### `GET /api/v1/admin/remittances/{remittanceId}`
**Summary:** One settlement with its covered orders.

**Success response `200`:** the remittance object.

**Error responses:** `404 RESOURCE_NOT_FOUND`.

---

### `POST /api/v1/admin/remittances/{remittanceId}/cancel`
**Summary:** Void a settlement and return its orders to unpaid. The remittance row is kept (`status: CANCELLED`) for reconciliation history.

**Query params:** `reason` (required, non-blank — appended to the stored note).

**Success response `200`:** the remittance with `status: "CANCELLED"`. The note becomes `<reason>` if the remittance had no note yet, or `<original note> | CANCELLED: <reason>` if one already existed.

**Error responses:** `404 RESOURCE_NOT_FOUND`, `400 INVALID_PARAMETER` (`reason` omitted from the query string entirely — it is a mandatory `@RequestParam` with no default, so Spring rejects the request before the controller runs), `400 VALIDATION_FAILED` (`reason` sent but blank, e.g. `?reason=`), `409 INVALID_STATUS_TRANSITION` (already cancelled).

---

## Product Bulk Import
Base path: `/api/v1/admin/product-imports` (ROLE_ADMIN)

Bulk product upload from Excel, in two steps so nothing reaches the catalogue unreviewed: **upload** parses and validates the sheet and stores the result as a *preview*; **commit** writes every product in one transaction, and is allowed only when no row has an error. The template **is the furniture workbook** (`docs/01  Bar Stools.xlsx`): the main sheet «كرسي البار» (44 columns, A–AR) and the «SEO» sheet (25 columns, A–Y), joined by SKU. The upload accepts **only** a file whose two sheets carry exactly those header rows, cell for cell and in the same order (extra sheets such as `Eng` or `Dropdawon` are ignored). Anything else fails with `400 IMPORT_TEMPLATE_MISMATCH` and a message naming the sheet and each differing column.

**Where each value comes from.** `sku` = main A. Category, slug and meta title/description = SEO sheet (B «القسم», T, P–S; «كراسي بار» finds the shop category «كراسي البار»). Name = main AO/AP (SEO!E/F if empty); short description = main AJ; descriptions = main AQ/AR (SEO!N/O if empty). Price = main AN, else SEO!M, else main AG; price before discount = main AF; opening stock = main AH. Main D–AE and AI become specification attributes. Ignored: product name column B, image code C, seller notes AL, and SEO keywords/sizes. A SKU with no SEO row is an error (`SEO_ROW_MISSING`).

**Row semantics.** One row = one product with one variant (`sku` = the variant SKU). The sheet has no fulfilment/size/assembly columns, so new products are `MADE_TO_ORDER`. Every row creates a `DRAFT` product with its inventory row; publishing is done afterwards from the product list (`POST /admin/products/bulk-status`). **A SKU is unique across the whole shop** (archived products included, a SKU is never reused): a row whose SKU already belongs to a product is an error (`SKU_EXISTS`, naming that product), exactly like a SKU repeated in the sheet. So re-uploading an already imported sheet is refused row by row until the SKUs are changed.

**Review screen.** `GET /{id}` for the totals (`canSubmit`), `GET /{id}/rows` for the rows, **invalid rows first** then sheet order (`status=ERROR` or `VALID` narrows). `validRows + errorRows = totalRows` always; Each row carries `data` (the parsed values), `values` (the same values as flat text by field key, for the editor), `specifications` (every specification the sheet can carry, filled or not: `code`, `key`, `label`, `kind` TEXT/NUMBER/BOOLEAN, `value`) and `messages[]`. A message says where it is: `column` (header text), `field` (the editor key, e.g. `price`, `spec_width_cm`), `cell` (the cell of the uploaded file, e.g. `AN5` or `SEO!T7`), plus `severity` ERROR/WARNING, `code` and `message`. The client branches on `code`.

### `GET /api/v1/admin/product-imports/template`
**Summary:** The template `.xlsx`: the furniture workbook with its two data sheets as **headers only (no data rows)** and the `Dropdawon` list sheet its dropdowns use. Header styling, right-to-left layout and data validation are the original ones. Uploaded as downloaded it is refused with `400 IMPORT_EMPTY`.

**Success response `200`:** binary `.xlsx`, `Content-Disposition: attachment; filename="product-import-template.xlsx"`.

---

### `POST /api/v1/admin/product-imports`
**Summary:** Step 1. Multipart field `file` (`.xlsx`, up to the multipart limit, at most 2,000 product rows). Saves nothing to the catalogue.

**Success response `201`:** `ImportBatchResponse` — `id`, `fileName`, `status` (`PREVIEW`), `totalRows`, `validRows`, `errorRows`, `warningRows`, `canSubmit`, `createdAt`, `committedAt`.

**Error responses:** `400 FILE_REQUIRED` · `400 UNSUPPORTED_FILE_TYPE` (not an `.xlsx`) · `400 IMPORT_TEMPLATE_MISMATCH` · `400 IMPORT_EMPTY` · `400 IMPORT_TOO_MANY_ROWS` · `413 FILE_TOO_LARGE`.

---

### `GET /api/v1/admin/product-imports` · `GET /api/v1/admin/product-imports/{id}`
**Summary:** Recent imports (paginated, newest first) · one import's totals. `404 IMPORT_BATCH_NOT_FOUND`.

---

### `GET /api/v1/admin/product-imports/{id}/rows?status=&page=&size=`
**Summary:** The rows for review, paginated (`PageResponse<ImportRowResponse>`, default size 50). `status` = `VALID` or `ERROR`, omitted for all.

**Row codes:** `REQUIRED` · `INVALID_CELL` · `INVALID_NUMBER` · `NEGATIVE` · `TOO_LONG` · `TOO_MANY_DECIMALS` · `NOT_WHOLE` · `TOO_LARGE` · `INVALID_VALUE` · `OUT_OF_RANGE` · `INVALID_SKU` · `INVALID_SLUG` · `ENGLISH_NAME_REQUIRED` · `PRICE_ZERO` · `COMPARE_AT_BELOW_PRICE` · `UNKNOWN_CATEGORY` · `AMBIGUOUS_CATEGORY` · `SIZE_REQUIRED` · `SLUG_TAKEN` · `DUPLICATE_SKU` · `DUPLICATE_SLUG` · `ATTRIBUTE_SETUP` · `SEO_ROW_MISSING` · `SKU_EXISTS` (errors); a problem in a **specification** cell (`INVALID_NUMBER`, `INVALID_VALUE`, `OUT_OF_RANGE`, `TOO_LONG`, `INVALID_CELL`) is only a warning and the cell is skipped. `NO_DESCRIPTION` (warnings, never block).

---

### `PUT /api/v1/admin/product-imports/{id}/rows/{rowNo}`
**Summary:** Fixes one row of a preview without uploading again. Body `{"values": {"price": "2650", "category": "كراسي البار"}}`: keys are the row's `values` keys (core: `sku, category, name_ar, name_en, short_ar, desc_ar, desc_en, meta_title_ar, meta_title_en, meta_desc_ar, meta_desc_en, slug, price, compare_at, stock`; specifications: `spec_<attribute code lowercase>`). Only the keys sent change; an empty text clears. All values are text, so a mistyped number comes back as a finding, not as a rejected request. The row is checked exactly like an uploaded one, then the **whole batch is recounted**, because a duplicate SKU/slug involves other rows. The uploaded file is never changed; commit writes the edited values.

**Success response `200`:** `ImportRowUpdateResponse` — `batch` (new counts and `canSubmit`), `row`, and `affected`: the OTHER rows whose result changed because of this edit (a duplicate SKU or slug cleared or appeared), so the screen can update them in place.

**Error responses:** `400 VALIDATION_FAILED` (a key that is not editable) · `404 IMPORT_ROW_NOT_FOUND` · `404 IMPORT_BATCH_NOT_FOUND` · `409 IMPORT_BATCH_NOT_PENDING`.

---

### `GET /api/v1/admin/product-imports/{id}/sku-check?sku=&rowNo=`
**Summary:** Is this SKU unique? For the row editor, before the row is saved. `rowNo` is the row being edited, so it does not clash with itself. `status`: `AVAILABLE` (unique) · `DUPLICATE_IN_FILE` (another row of this sheet has it, `rowNos` says which: an error) · `IN_CATALOG` (a product already uses it, so it is an error: a SKU is never reused; `productId`, `productName`) · `EMPTY`.

---

### `POST /api/v1/admin/product-imports/{id}/commit`
**Summary:** Step 2. Re-checks every row against the catalogue as it is now, then writes all products in one transaction: all or none. New products are `DRAFT`.

**Success response `200`:** `ImportCommitResponse` — `batchId`, `created`, `note`.

**Error responses:** `409 IMPORT_HAS_ERRORS` (a row has an error, or the catalogue changed since the preview; nothing saved) · `409 IMPORT_BATCH_NOT_PENDING` (already submitted or discarded) · `409 IMPORT_BATCH_EXPIRED` (preview older than 24 hours) · `404 IMPORT_BATCH_NOT_FOUND`.

---

### `DELETE /api/v1/admin/product-imports/{id}`
**Summary:** Discard a preview (the rows are kept for the record). `204`. `409 IMPORT_BATCH_NOT_PENDING` if it was already submitted or discarded.

---


## Product Image Import

Pictures for products, matched by **file name = SKU**. Admin only (`/api/v1/admin/**`). Two steps: `match` (names only, nothing written), then `bulk` (a few files at a time). Run it after the products exist (they are created by the Excel import or by hand); it does not touch the Excel template.

**Naming rule.** `SKU.ext` is the product's main image; `SKU_2.ext`, `SKU_3.ext` … are extra images in that order (positions 1–20). The SKU is compared case-insensitively after Unicode NFKC, with zero-width characters removed and Arabic-Indic digits read as digits. Only the last extension is dropped and its value is irrelevant; the file's bytes decide what it is (`ImageSniffer`: JPEG, PNG, WebP, AVIF). A name that fits two SKUs (`X_2` when both `X` and `X_2` exist) is `AMBIGUOUS_NAME`, never guessed. A near miss (`CH101 (1).jpg`, `CH101 - Copy.jpg`, `CH101.jpg.jpg`, `CH 101.jpg`) is suggested, never attached.

### `POST /api/v1/admin/product-images/match`
**Request** `ImageMatchRequest`: `mode` (`SKIP`|`ADD`|`REPLACE`), `files` (1–5000 × `{ name, sizeBytes, folder? }`).
**Response `200`** `ImageMatchResponse`:
```json
{
  "mode": "SKIP",
  "summary": { "files": 8, "toUpload": 3, "productsSkipped": 0, "products": 2, "conflicts": 1, "unmatched": 3, "productsWithoutImage": 57 },
  "products": [
    {
      "sku": "CH101", "productId": 9, "nameAr": "كرسي بار حديد…", "nameEn": "Iron Bar Stool…",
      "categoryName": "كراسي بار", "status": "DRAFT", "existingImageCount": 0,
      "action": "ATTACH",
      "files": [
        { "name": "CH101.jpg",   "folder": "كراسي بار", "position": 1, "sizeBytes": 2410000, "upload": true },
        { "name": "CH101_2.png", "folder": "كراسي بار", "position": 2, "sizeBytes": 1820000, "upload": true }
      ]
    }
  ],
  "conflicts": [
    { "sku": "CH109", "reason": "DUPLICATE_POSITION",
      "files": [ { "name": "CH109.jpg", "folder": "كراسي بار", "position": 1, "sizeBytes": 1 },
                 { "name": "CH109.png", "folder": "كراسي", "position": 1, "sizeBytes": 1 } ] }
  ],
  "unmatched": [
    { "name": "CH101 (1).jpg", "sizeBytes": 1000, "reason": "NO_PRODUCT", "suggestionSku": "CH101", "suggestionPosition": 1 },
    { "name": "CH110.heic",    "sizeBytes": 1000, "reason": "UNSUPPORTED_FORMAT", "sku": "CH110" },
    { "name": "Thumbs.db",     "sizeBytes": 1000, "reason": "NOT_AN_IMAGE" }
  ],
  "productsWithoutImage": { "total": 57, "items": [ { "productId": 12, "sku": "CH111", "nameAr": "…", "nameEn": "…" } ] }
}
```
`400 VALIDATION_FAILED` for an empty list or a missing mode.

### `POST /api/v1/admin/product-images/bulk`
**Request** `multipart/form-data`: `runId` (UUID, the same for every request of one run), `mode` (default `SKIP`), `files` (1–12; each ≤ 5 MB, request ≤ 10 MB). The file's own name is the SKU rule; resized bytes are fine.
**Response `200`** `ImageBulkResponse` (one result per file, in order; a rejected file does not fail the request):
```json
{
  "runId": "5f0c2a4e-1b7d-4d0e-9c53-2f7c1a9b6e11",
  "mode": "SKIP",
  "counts": { "attached": 1, "skipped": 1, "rejected": 1, "failed": 0 },
  "results": [
    { "name": "CH101.jpg",   "status": "ATTACHED", "sku": "CH101", "productId": 9, "imageId": 311,
      "url": "http://localhost:8081/uploads/products/2026/10/3a….webp" },
    { "name": "CH102.jpg",   "status": "SKIPPED",  "code": "HAS_IMAGES", "sku": "CH102", "productId": 10 },
    { "name": "CH103.jpg",   "status": "REJECTED", "code": "NOT_AN_IMAGE", "sku": "CH103", "productId": 11 }
  ]
}
```
Result codes: SKIPPED `HAS_IMAGES` · `DUPLICATE_IMAGE`; REJECTED `NO_MATCH` · `AMBIGUOUS_NAME` · `UNSUPPORTED_FORMAT` (HEIC and similar) · `NOT_AN_IMAGE` · `TOO_LARGE` · `EMPTY_FILE` · `PRODUCT_ARCHIVED` · `LIMIT_REACHED` · `DUPLICATE_POSITION`; FAILED `SERVER_ERROR` (retry).
**Errors:** `400 VALIDATION_FAILED` (runId is not a UUID) · `400 FILE_REQUIRED` · `400 IMAGE_IMPORT_TOO_MANY_FILES` (more than 12) · `413` above the request limit.

**Behaviour.** Each file is its own transaction: the product row is locked (`PESSIMISTIC_WRITE`), then "has images before this run", duplicate hash, duplicate place, the 20-image limit and the main image are decided on what is stored. A file is written to disk before its row, and deleted again if the transaction does not commit (`StorageTransactionSupport`); replaced files are deleted only after commit. `SKIP` leaves a product that had images before the run; images added by the same `runId` do not count, so a product's files may arrive in separate requests. `REPLACE` removes only images from before the run. The main image is the lowest position of the run unless the product already had a main image (`ADD`). Alt text comes from the product's Arabic and English names. A single-variant product shares its images; with several active variants the image goes on the variant whose SKU the name carried.

**Publishing without an image** is allowed and warned: `POST /admin/products/bulk-status` returns `warnings: [{ id, name, code: "NO_IMAGE" }]` for products that went live with no image.

**Known gaps.** No sweep of orphan files after a process crash between the disk write and the commit. No server-side resizing or thumbnails (`thumb_url` stays empty); the screen resizes in the browser. The Excel template's column C («كود الصور») is ignored and holds the category label in the real sheet.

---


## Product Reviews

A customer reviews a product once, after an order of theirs that carried it is `DELIVERED`. A review is `PENDING` and visible only to its author and staff until staff approve it; editing an approved or rejected review sends it back to `PENDING`. Only `APPROVED` reviews are public. A product's `ratingAvg` and `ratingCount` (on list and detail responses, absent/0 when none) are computed from approved reviews only.

### `GET /api/v1/products/{slug}/reviews` (public)
Query: `page`, `size` (default 10). Newest first. `404 PRODUCT_NOT_FOUND` for an unknown or not-on-sale slug.
```json
{
  "average": 3.50,
  "count": 2,
  "breakdown": { "5": 1, "4": 0, "3": 0, "2": 1, "1": 0 },
  "reviews": { "content": [
    { "id": 12, "reviewerName": "Ahmed M.", "rating": 5, "comment": "ممتاز جدا", "createdAt": "2026-11-03T10:15:00Z" }
  ], "page": 0, "size": 10, "totalElements": 2, "totalPages": 1, "first": true, "last": true, "empty": false }
}
```
`reviewerName` is the first name and the initial of the last. `average` is absent when `count` is 0.

### Customer — `/api/v1/me/reviews` (signed in)
| Call | What |
|---|---|
| `GET /me/reviews/eligible` | `[{ productId, slug, name, imageUrl, orderNumber }]`: products on a delivered order of mine with no review of mine |
| `GET /me/reviews?page=&size=` | my reviews, newest first (`PageResponse<MyReviewResponse>`); every state is visible to me |
| `POST /me/reviews` | `{ productId, rating 1-5, comment? ≤2000 }` ⇒ `201 MyReviewResponse` (status PENDING) |
| `PUT /me/reviews/{id}` | `{ rating, comment? }` ⇒ `MyReviewResponse`, back to PENDING |

```json
{
  "id": 12, "productId": 9, "productSlug": "iron-bar-stool-ch101", "productName": "كرسي بار حديد…",
  "orderNumber": "RYL-2026-000123", "rating": 5, "comment": "ممتاز جدا",
  "status": "PENDING", "createdAt": "2026-11-03T10:15:00Z", "updatedAt": "2026-11-03T10:15:00Z"
}
```
`moderationNote` appears only on a `REJECTED` review. Errors: `403 REVIEW_NOT_ELIGIBLE` (no delivered order carried it), `409 REVIEW_ALREADY_EXISTS`, `404 REVIEW_NOT_FOUND` (also for another customer's review id), `404 PRODUCT_NOT_FOUND`, `400 VALIDATION_FAILED` (rating outside 1-5, comment too long), `401` signed out.

### Staff — `/api/v1/admin/reviews` (ROLE_ADMIN)
| Call | What |
|---|---|
| `GET /admin/reviews?status=&productId=&rating=&q=&page=&size=` | `PageResponse<AdminReviewResponse>`, newest first. `status` PENDING / APPROVED / REJECTED, omit for all. `q` searches comment, reviewer name and order number |
| `GET /admin/reviews/counts` | `{ pending, approved, rejected, total }` for the tabs and the sidebar badge |
| `POST /admin/reviews/{id}/approve` | body `{ note? }` optional ⇒ the review is public |
| `POST /admin/reviews/{id}/reject` | body `{ note? }` optional; also how an approved review is taken down («hide»). The note is shown to the customer |
| `POST /admin/reviews/bulk` | `{ action: APPROVE\|REJECT, ids: [≤500], note? }` ⇒ `{ action, requested, succeeded: [ids], skipped: [{ id, reason }] }`; each review is its own transaction; reasons `REVIEW_NOT_FOUND`, `ALREADY_APPROVED`, `ALREADY_REJECTED` |
| `DELETE /admin/reviews/{id}` | permanent (spam); `204`, then `404` |

```json
{
  "id": 12, "productId": 9, "productSlug": "iron-bar-stool-ch101", "productName": "كرسي بار حديد…",
  "customerId": 41, "customerName": "Ahmed Mansour", "reviewerName": "Ahmed M.",
  "orderNumber": "RYL-2026-000123", "rating": 5, "comment": "ممتاز جدا", "status": "APPROVED",
  "moderatedBy": 3, "moderatedAt": "2026-11-03T11:00:00Z", "createdAt": "2026-11-03T10:15:00Z"
}
```
`409 REVIEW_ALREADY_DECIDED` when a single approve/reject finds the review already in that state. Every decision writes an audit entry `REVIEW_MODERATED` (entity `PRODUCT_REVIEW`, old and new status, the note, the actor).

**Schema:** `V26__product_review.sql` (`product_review`, unique per customer and product). The averages are an `@Formula` on `Product` over the approved rows, like `minPrice`, so there is nothing to keep in sync.

**Not built:** customer e-mail on approval or rejection, review photos, a rate limit on writing, a dashboard tile (the sidebar badge shows the waiting count).

---


## SEO, FAQs and the Team

The SEO team edits what search engines read, and writes FAQs, from their own corner of the admin. Roles: `ADMIN` (everything) and `SEO_EDITOR`, which is allowed ONLY on `/api/v1/admin/seo/**` and `/api/v1/admin/faqs/**` (every other admin path answers `403` to it). The owner gives each person's own account a role in the Team screen instead of sharing a login. Schema: `V27__faq_and_seo.sql` (`faq_item`, `seo_page`, the `SEO_EDITOR` role).

### Public (no sign-in)
| Call | What |
|---|---|
| `GET /products/{slug}/faqs` | published FAQs of a product, in order (`404 PRODUCT_NOT_FOUND` if not on sale) |
| `GET /categories/{id}/faqs` | published FAQs of a category (`404 CATEGORY_NOT_FOUND`) |
| `GET /faqs?topic=` | the general FAQ; topics `GENERAL, ORDERS, SHIPPING, PAYMENT, RETURNS, CUSTOM_WORK, CHECKOUT` |
| `GET /seo/pages/{key}` | `{ title?, description?, noindex }` of a static page; keys `HOME, PRODUCTS, ABOUT, CONTACT, PORTFOLIO, CUSTOM_REQUEST, FAQ`; an unknown key is `200` with nothing set |
| `GET /seo/sitemap.xml`, `GET /seo/robots.txt` | built from what is on sale; the storefront server serves them at `/sitemap.xml` and `/robots.txt` |

FAQ answer in the language of `Accept-Language` (Arabic when the English pair is missing):
```json
[
  { "id": 4, "question": "كم يستغرق التوصيل؟", "answer": "من 3 إلى 7 أيام عمل حسب المحافظة.", "topic": "SHIPPING" }
]
```
The sitemap lists the static pages (not the ones marked `noindex`), categories that have products, ACTIVE products and published portfolio items, with `velora.seo.site-url` (env `SITE_URL`) as the origin. `robots.txt` closes `/admin /me /auth /cart /checkout /wishlist` and names the sitemap.

### SEO — `/admin/seo` (ADMIN or SEO_EDITOR)
| Call | What |
|---|---|
| `GET /admin/seo/overview` | counts, measured on the Arabic text of products on sale, active product categories and the static pages |
| `GET /admin/seo/products?q=&filter=&status=&page=&size=` | products with their SEO text; `filter`: `ALL, MISSING_TITLE, MISSING_DESCRIPTION, TOO_LONG, DUPLICATE, NO_FAQ`; `status` ACTIVE or DRAFT; archived never listed; size at most 100 |
| `PUT /admin/seo/products/{id}` | body `{ metaTitleAr, metaDescriptionAr, metaTitleEn, metaDescriptionEn }`; a blank value clears it; the English pair is ignored when the product has no English translation. Nothing else of the product changes |
| `GET /admin/seo/categories`, `PUT /admin/seo/categories/{id}` | the same for product categories |
| `GET /admin/seo/pages`, `PUT /admin/seo/pages/{key}` | static pages; body `{ titleAr, descriptionAr, titleEn, descriptionEn, noindex }`; `404 SEO_PAGE_NOT_FOUND` |

```json
{
  "products":   { "total": 154, "missingTitle": 120, "missingDescription": 120, "titleTooLong": 3,
                  "descriptionTooLong": 5, "duplicateTitle": 2, "withoutFaq": 154 },
  "categories": { "total": 12, "missingTitle": 12, "missingDescription": 12, "withoutFaq": 12 },
  "pages":      { "total": 7, "missingTitle": 7, "missingDescription": 7 },
  "faqs":       { "published": 0, "drafts": 0 }
}
```
`SeoRowResponse` (products and categories; empty texts are absent, `duplicateTitle` is true when another live product has the same Arabic title):
```json
{ "id": 9, "slug": "iron-bar-stool-ch101", "status": "ACTIVE", "name": "كرسي بار حديد…",
  "metaTitleAr": "كرسي بار حديد أبيض | رويال آيرون", "metaDescriptionAr": "…",
  "metaTitleEn": "White iron bar stool", "metaDescriptionEn": "…", "faqCount": 2, "duplicateTitle": false }
```
Every change writes an audit entry `SEO_CHANGED` listing the changed texts old and new, with the actor.

### FAQs — `/admin/faqs` (ADMIN or SEO_EDITOR)
| Call | What |
|---|---|
| `GET /admin/faqs?scope=&targetId=&status=&topic=&q=&page=&size=&sort=position,asc` | every state, `PageResponse<AdminFaqResponse>` |
| `POST /admin/faqs`, `PUT /admin/faqs/{id}` | `{ scope PRODUCT\|CATEGORY\|GENERAL, targetId?, topic?, questionAr, answerAr, questionEn?, answerEn?, position?, status DRAFT\|PUBLISHED }`. PRODUCT and CATEGORY need `targetId`; GENERAL must not have one and defaults to topic GENERAL. English is stored only when BOTH question and answer are given. Plain text, at most 500 / 2000 characters |
| `DELETE /admin/faqs/{id}` | `204`, then `404 FAQ_NOT_FOUND` |
| `PUT /admin/faqs/reorder` | `{ ids: [...] }` in display order ⇒ `{ reordered }` |
| `POST /admin/faqs/bulk-status` | `{ ids: [≤500], status }` ⇒ `{ changed }` |

```json
{ "id": 4, "scope": "PRODUCT", "targetId": 9, "targetName": "كرسي بار حديد…", "topic": null,
  "questionAr": "هل الكرسي يحتاج تركيب؟", "answerAr": "لا، يصل جاهزًا.", "questionEn": null, "answerEn": null,
  "position": 0, "status": "PUBLISHED", "createdAt": "2026-11-03T10:00:00Z", "updatedAt": "2026-11-03T10:00:00Z" }
```
Audited as `FAQ_CHANGED`.

### Team — `/admin/team` (ADMIN only)
| Call | What |
|---|---|
| `GET /admin/team` | accounts holding ADMIN or SEO_EDITOR: `[{ id, email, name, roles }]` |
| `GET /admin/team/lookup?email=` | one account by email (case-insensitive); `404 TEAM_USER_NOT_FOUND` |
| `PUT /admin/team/{userId}/roles` | `{ roles: ["ADMIN"\|"SEO_EDITOR"] }`, exactly the staff roles the account should have; an empty list makes it a customer again. `409 TEAM_SELF_CHANGE` for your own account, `409 TEAM_LAST_ADMIN` when it would leave no administrator, `400` for any other role |

A role change is audited (`PERMISSION_CHANGED`) and reaches the person's session at their next sign-in or token refresh, because roles travel inside the access token.

**Storefront head.** The Angular app now sets, on every page, the title, description, canonical URL, robots, Open Graph and Twitter tags; product pages add Product (price, stock, rating from the reviews) and BreadcrumbList structured data; FAQ blocks add FAQPage data built from exactly the questions drawn. Private areas (`/admin /me /auth /cart /checkout /wishlist`) are `noindex`.

**Known limits.** The shop is indexed in Arabic only: English and Arabic share one URL (a language toggle), so there is no hreflang. Slugs cannot be edited from the SEO screens, and there is no redirects table. Page caching, if added, must be cleared when a text changes.

---

## Health Check
Base path: `/api/v1`

### `GET /api/v1/ping`
**Auth:** Public
**Summary:** Liveness check — confirms the service is up and returns the current server time in UTC.

**Success response `200`:**
```json
{ "status": "ok", "service": "velora-api", "time": "2026-08-12T10:04:11.123456Z" }
```
