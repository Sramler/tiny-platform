# BFF production edge baseline

主应用发布时，同一批次切换前端、网关和所有后端节点。浏览器文档导航使用 `GET /login`，表单提交使用 `POST /login` 并受网关登录限流。旧版前端或调用脚本需要随发布切换，旧提交地址已移除。

This is a **template**, not evidence that a production environment has been deployed.
Supported baseline: one public TLS-terminating Nginx gateway (multiple workers), two or more
private application nodes, one shared JDBC/Redis Session store. No `/api` prefix, sticky
sessions, browser Bearer credentials or new application security exemptions.

## Render and stage

1. Build Vue with `npm --prefix tiny-platform-ui run build-only`; deploy
   the resulting `dist` with the same application version. The template serves static
   files and precisely distinguishes documented SPA collisions from API/download routes.
2. Inject values from `gateway.env.example` outside version control; private keys never
   enter this repository. Render with `node deploy/bff/render-nginx.mjs /run/tiny-bff/nginx.conf`.
3. Run `nginx -p /run/tiny-bff/ -c /run/tiny-bff/nginx.conf -t` before an approved reload.
   Do not expose application ports publicly; allow only the gateway and operational probes.
4. Run backend profile `prod` with the same shared store, namespace/table, schema version,
   signing keys and `TINY_SESSION_TIMEOUT` on every node. `prod` rejects memory and insecure
   Cookie overrides. The template assumes the public edge receives client connections
   directly, **not** through an undocumented CDN/LB.
5. Set `TINY_TRUSTED_PROXY_PATTERN` to the exact source addresses of this gateway. Tomcat's
   native forwarding support resolves scheme/client IP; application code consumes
   `getRemoteAddr()` only. Never set internal proxies to an empty/trust-all pattern.

The gateway replaces client-supplied forwarding headers, fixes the upstream authority,
and does not log query strings, Cookie or Authorization. Verify the firewall independently:
application-level IP parsing does not substitute for restricting backend reachability.

## Security and rate-limit boundary

- HSTS is enabled without `includeSubDomains`/preload: those require separate domain ownership review.
- CSP allows same-origin scripts, no `unsafe-eval`/inline script. Inline **styles** are
  allowed for Ant Design; `data:`/`blob:` image and worker sources support existing UI assets.
- All responses use `no-store` in this conservative baseline, including auth failures and
  rate-limit responses. Static-cache optimisation is a separate reviewed change.
- Password login and TOTP mutation/check endpoints share an IP quota: 10 requests/minute,
  burst 5, excess returns 429. Safe bootstrap requests do not consume the quota.
- Nginx shared-memory quotas are shared **between workers of this gateway**, not independent
  gateway hosts. Scaling the public edge requires shared rate limiting (or an explicitly
  reviewed aggregate budget) and new concurrent acceptance tests. Application password/TOTP
  account lockout remains enabled; this template does not replace it.
- No automatic retry of already-sent non-idempotent requests is enabled. A failed node may
  cause a single in-flight write to fail; the client must not blindly replay it.

## Executable gates

Prerequisites: Node 22, Java 21, Maven with access to the pinned Camunda fork, installed webapp
dependencies/Playwright Chromium, MySQL CLI/server. Gateway tests additionally require Nginx
and OpenSSL; Redis tests require redis-cli and a test server (or redis-server for the owned mode).
The cluster harness starts application nodes sequentially, owns their lifecycle, and writes
private local diagnostics under `tiny-platform-boot/target/bff-cluster-*`. A cleanup failure fails
the gate even if all Playwright assertions passed. Do not run same-module Maven gates concurrently.

```sh
# Real Nginx/TLS, isolated stub upstreams: proxy contract only, NOT application E2E.
node --test deploy/bff/gateway.test.mjs

# Real application + MySQL, two nodes, real browser login + HTTP safety mutations.
# Requires local test DB credentials and dedicated E2E identities in .env.e2e.local.
# Each run creates/drops only its own e2e_bff_<random> database. Redis also has an owned namespace.
node scripts/platform/verify-bff-cluster.mjs jdbc
node scripts/platform/verify-bff-cluster.mjs redis
# If no test Redis is running, explicitly request an owned loopback-only temporary server:
BFF_START_REDIS=1 node scripts/platform/verify-bff-cluster.mjs redis

# Read-only deployed HTTPS smoke, using a storageState from a REAL authorised login.
BFF_BASE_URL=https://app.example.com BFF_STORAGE_STATE=/secure/path/login-state.json \
  node deploy/bff/verify-production.mjs
```

Production smoke verifies normal certificate validation (use `NODE_EXTRA_CA_CERTS` for a
private CA, never disable TLS verification). Without authenticated state it returns **2**,
not a complete green result. Keep login-state files private, short-lived, and delete after use.
The smoke does not load-test login or change accounts. Real domain/certificate issuance,
firewall rules, production node-loss drills and rollout approval remain environment-owned
acceptance items; local green cannot check those boxes.

CI definition: `.github/workflows/verify-bff-production-baseline.yml`. PR runs the lightweight
gateway contract; Nightly/manual dispatch additionally runs the real JDBC/Redis cluster matrix.
The matrix does not replace the existing full business real-link suites or production acceptance.

## Rollback

Keep the previous rendered gateway config and matching static/application release. Syntax
check before reload; roll back that release/config as a unit if routes or headers regress.
Do not turn off CSRF/Secure or re-enable browser Bearer as a rollback. Rolling back a Session
serialization change may require deliberate global logout; never mix incompatible releases
and claim session continuity. Do not drop shared production Session tables or flush Redis.

References: [Spring Boot native proxy support](https://docs.spring.io/spring-boot/how-to/webserver.html),
[Nginx request limiting](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html),
[Nginx map rules](https://nginx.org/en/docs/http/ngx_http_map_module.html).
