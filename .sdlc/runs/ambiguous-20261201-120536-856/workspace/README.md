# URL Shortener — Spring Boot 3 WebFlux

A fully reactive URL shortener (Netty + R2DBC). It includes the core shortening APIs, click analytics and production-style reliability features.

## Build & run

Requires **JDK 17+** and **Maven 3.9+**.

```bash
mvn clean package            # runs integration tests, produces target/url-shortener.jar
java -jar target/url-shortener.jar
```

The app starts on `http://localhost:8080` with an **in-memory H2** database, so you need no setup. Data resets on restart.

Skip tests: `mvn clean package -DskipTests`
Change port: `java -jar target/url-shortener.jar --server.port=9090` (also set `--app.base-url=http://localhost:9090`)

### Persistent (PostgreSQL)

```bash
docker compose up --build     # Postgres + app with the "postgres" profile
# or, against your own Postgres:
java -jar target/url-shortener.jar --spring.profiles.active=postgres \
     --DB_URL=r2dbc:postgresql://localhost:5432/shortener --DB_USER=... --DB_PASSWORD=...
```

The schema (`schema.sql`) is applied automatically and works on both H2 and PostgreSQL.

## Testing with Postman

Import `postman/URL-Shortener.postman_collection.json`. Run **Create short URL** first. It saves the generated code into `{{code}}`, and every other request uses it. Redirect requests have *follow redirects* turned off, so you see the raw `302` and `Location` header.

## API

| Method | Path | Description |
|---|---|---|
| POST | `/api/v1/urls` | Create a short URL. Body: `url` (required), `customAlias`, `ttlSeconds` **or** `expiresAt` |
| POST | `/api/v1/urls/bulk` | Create up to 100 at once. Each item can succeed or fail on its own |
| GET | `/api/v1/urls?page=0&size=20` | Paged list, newest first |
| GET | `/api/v1/urls/{code}` | Metadata incl. lifetime click count |
| PATCH | `/api/v1/urls/{code}` | Change `url`, `active`, `expiresAt`, or `removeExpiry: true` |
| DELETE | `/api/v1/urls/{code}` | Delete the link and its click history (204) |
| GET | `/{code}` | **Redirect** → `302` (`404` unknown, `410` disabled/expired) |
| GET | `/api/v1/urls/{code}/analytics?days=30` | Clicks, unique visitors, by-day series, top referrers, browsers, OS, devices |
| GET | `/actuator/health`, `/actuator/metrics`, `/actuator/prometheus` | Ops |

Example:

```bash
curl -s -X POST localhost:8080/api/v1/urls -H 'Content-Type: application/json' \
     -d '{"url":"https://spring.io","customAlias":"spring","ttlSeconds":3600}'
curl -i localhost:8080/spring
curl -s localhost:8080/api/v1/urls/spring/analytics
```

Errors use RFC 7807 `application/problem+json`, and validation errors include a per-field `errors` map.

## Design & reliability features

| Concern | How it's handled |
|---|---|
| **Code generation** | 7-char random Base62 from `SecureRandom` (≈3.5 trillion combinations, not enumerable). The DB unique constraint is the source of truth. On a collision the service retries up to 5× with a fresh code. |
| **Custom aliases** | Regex-validated, reserved words blocked (`api`, `actuator`, …), and `409` on conflict, even under concurrent requests. |
| **Input safety** | http/https only, max length 2048, and it refuses to shorten links back to itself (prevents redirect loops). |
| **Fast redirects** | A Caffeine cache in front of the DB, invalidated on update/delete. Hit and miss metrics appear under `cache.gets{cache=redirectCache}`. |
| **Analytics off the hot path** | A redirect only `offer()`s into a bounded queue. A background loop batch-inserts events and updates counters once per code per batch. A slow DB never slows redirects. |
| **Back-pressure / load shedding** | When the queue is full, events are dropped and counted (`shortener.clicks.dropped`) instead of exhausting memory. Queue state is visible in `/actuator/health` → `clickBuffer`. |
| **Graceful shutdown** | In-flight requests finish (`server.shutdown=graceful`) and pending click events are flushed before exit. |
| **Rate limiting** | Per-IP token buckets with separate budgets for writes (30/min), API reads (120/min) and redirects (300/min). Returns `429` with `Retry-After` and `X-RateLimit-*` headers. |
| **Timeouts** | Every DB call has a timeout (`app.db-timeout`, 3s). A timeout returns `503` instead of a hung connection. |
| **Connection pooling** | r2dbc-pool with a validation query. |
| **Privacy** | IPs are stored only as salted SHA-256 hashes (still good for unique-visitor counts), and only the referrer host is kept. |
| **Tracing** | Every response carries an `X-Request-Id` (taken from the incoming request or generated). |
| **Observability** | Custom Micrometer metrics (`shortener.urls.created`, `shortener.redirects`, `shortener.clicks.*`, `shortener.ratelimit.rejected`), plus a Prometheus endpoint. |
| **Why 302, not 301** | A 301 is cached by browsers, so repeat clicks would never reach the server and analytics would undercount. Switch with `app.redirect-status=301`. |

## Configuration (`application.yml`)

```yaml
app:
  base-url: http://localhost:8080   # env APP_BASE_URL – used to build shortUrl
  code-length: 7
  redirect-status: 302
  db-timeout: 3s
  rate-limit: { enabled: true, write-per-minute: 30, read-per-minute: 120, redirect-per-minute: 300 }
  cache:      { max-size: 10000, ttl: 10m }
  analytics:  { queue-capacity: 10000, batch-size: 500, flush-interval: 1s, ip-salt: ${APP_IP_SALT} }
```

## Project layout

```
src/main/java/com/example/urlshortener
├── analytics/   ClickEventBuffer (async batching), AnalyticsService (SQL aggregations), health indicator
├── config/      AppProperties (typed config)
├── domain/      ShortUrl, ClickEvent (R2DBC entities)
├── dto/         Request/response records
├── exception/   ApiException + RFC 7807 handler
├── repository/  Reactive repositories
├── service/     UrlService (create/resolve/update/delete + cache)
├── util/        CodeGenerator, UrlValidator, ClientInfo (IP, UA parsing)
└── web/         UrlController, RedirectController, RateLimitFilter, RequestIdFilter
```

## Scaling notes (next steps)

- **Multiple instances:** move the cache and rate-limit buckets to Redis (`spring-boot-starter-data-redis-reactive`). Each node's in-memory buckets currently enforce limits per node.
- **High click volume:** replace the in-process queue with Kafka. The redirect publishes an event, and a consumer writes the aggregates.
- **Auth:** add Spring Security with API keys or JWT on `/api/**`. Leave `/{code}` public.
