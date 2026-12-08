# StayNest Hotel Booking Backend

StayNest contains two separate cooperating services: a Java 21/Spring Boot API that owns accounts, permissions, inventory, booking state, and Stripe operations; and a Python 3.12/FastAPI advisory service for recommendations, demand forecasts, bounded price suggestions, aggregate analytics, and explainable review signals. Private interview preparation is kept outside this repository.

## Project boundary

The repository identity is `Ashutosh601/staynest-hotel-booking-backend`; the working branch is `advanced-backend`. This checkout is separate from Wallet API. No Docker workflow is used. Do not push this branch without explicit approval.

## Services and API contracts

- Java REST API base path: `/api/v1`. OpenAPI UI: `/api/v1/swagger-ui.html`. Health: `/api/v1/actuator/health`.
- Python API: `/api/v1`; OpenAPI at `/openapi.json`, docs at `/docs`, probes at `/api/v1/health/live` and `/api/v1/health/ready`.
- Python endpoints: `POST /api/v1/recommendations`, `/forecasts`, `/prices/suggest`, `/analytics/summary`, `/risk/signals`.
- Python optimization endpoints: `POST /api/v1/optimization/allocate` for minimum-cost integer room allocation and `/api/v1/optimization/revenue` for discrete price-tier/inventory revenue optimization. Both use SciPy MILP; Java remains authoritative for live inventory and booking decisions.
- Java manager-only endpoint: `POST /api/v1/admin/advisory/price-suggestion`. It forwards only bounded forecast features and accepts an advisory multiplier in the range 0.8–1.5. Java remains responsible for all booking, inventory, permission, payment, and final-price decisions.
- When enabled, Java sends `X-Service-Token`; configure it to the same non-empty random secret as Python's `STAYNEST_SERVICE_TOKEN`. Configure a private service network and shared bounded `X-Correlation-ID` at ingress.

## Local development

### Java

Install JDK 21 and PostgreSQL 15 or newer. Set environment values; never commit secrets:

```powershell
$env:DATABASE_URL = 'jdbc:postgresql://localhost:5432/staynest'
$env:DATABASE_USERNAME = 'staynest_app'
$env:DATABASE_PASSWORD = '<local secret>'
$env:JWT_SECRET_KEY = '<at least 32 random bytes>'
$env:FRONTEND_URL = 'http://localhost:3000'
$env:STRIPE_SECRET_KEY = 'sk_test_...'
$env:STRIPE_WEBHOOK_SECRET = 'whsec_...'
$env:INTELLIGENCE_SERVICE_TOKEN = '<shared random token>'
$env:INTELLIGENCE_ENABLED = 'true'
$env:INTELLIGENCE_BASE_URL = 'http://localhost:8090'
./mvnw.cmd spring-boot:run
```

Stripe is restricted to test mode. Configure only an `sk_test_...` key and its test webhook signing secret. Live keys and live mode are rejected; no live payment flow is enabled. HTTPS is required in deployment so Secure refresh cookies are sent. Do not put payment secrets in a developer shell.

### Python

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r services/intelligence/requirements-dev.txt
$env:STAYNEST_SERVICE_TOKEN = '<same shared random token>'
$env:STAYNEST_ENV = 'development'
.\.venv\Scripts\python.exe -m uvicorn staynest_intelligence.api:app --app-dir services/intelligence/src --host 127.0.0.1 --port 8090
```

Set `STAYNEST_ENV=production` in a production deployment. The service refuses production startup without a token. Bind it only to a private interface. By default the forecaster uses seeded synthetic data; `STAYNEST_FORECAST_DATA_PATH` can load validated aggregate CSV history. Synthetic forecasts are demonstrators, not customer-demand evidence. Use approved history and monitored retraining before operational use.

## Database and lifecycle

Flyway owns the schema; Hibernate validates mappings. New databases run V1 through V7. V3 persists each booking's price breakdown snapshot; V4 aligns the user-role collection table with Hibernate's mapping; V5 adds durable refund reconciliation and the transactional outbox; V6 places refunds without provider references into manual review; V7 validates booking and inventory constraints. Keep production migrations reviewed and rehearsed on a production-like PostgreSQL copy. Use a least-privilege runtime role and a separate migration role.

Reservation dates use `[check-in, check-out)` semantics. Creation locks requested inventory rows and checks every night. Expiration uses PostgreSQL `FOR UPDATE SKIP LOCKED` in a scheduled batch. Stripe events are deduplicated by event ID. Refund requests persist a reconciliation task and stable provider idempotency key before provider calls; retries use leases and bounded exponential backoff, then move to manual review after repeated failure. Outbox events are written in the business transaction, claimed with leases, and delivered at least once with the event ID as an idempotency key. Configure the callback URL and receiver-side deduplication before enabling delivery. Neither Stripe network validation nor an external callback sink is configured in the local environment.

Dynamic Java pricing uses configured holiday dates, occupancy and urgency factors, surge multipliers, currency rounding, and configurable minimum/maximum multipliers. The nightly factor breakdown is stored with the booking amount in `pricing_breakdown` so the original quote can be reviewed after inventory changes.

## Verification

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
./mvnw.cmd --batch-mode --no-transfer-progress "-Dstaynest.postgres.it=true" verify
.\.venv\Scripts\python.exe -m pytest services/intelligence/tests -q --cov=staynest_intelligence
.\.venv\Scripts\python.exe -m ruff check services/intelligence
.\.venv\Scripts\python.exe -m pip_audit -r services/intelligence/requirements-dev.txt
.\.venv\Scripts\python.exe services/intelligence/scripts/train_forecast.py
```

Java unit tests use isolated H2; the opt-in PostgreSQL integration test targets a separate local PostgreSQL database and verifies migration/schema compatibility, refund/outbox persistence, expiry processing, actual loopback callback delivery, hotel search, and 20 repeated inventory contention contests. GitHub Actions installs native PostgreSQL on the runner for this test; no Docker is used. Python tests use Starlette `TestClient`. Latest verified counts and coverage are maintained in `docs/requirements-audit.md`.

Final clean local verification on 2026-12-08: Java Maven `clean verify` passed 42 tests (0 failed, 0 skipped), including 11 PostgreSQL integration tests against native PostgreSQL 17.9 and Flyway schema version 7. JaCoCo line coverage was 48.4% and branch coverage 46.7%. Python passed 18 tests (0 failed) at 94% statement coverage; Ruff, mypy (4 source files), `pip check`, and `pip-audit` passed. OSV findings led to a tested upgrade to Spring Boot 4.1.3 / Spring Framework 7.0.11; the current dependency scan is recorded in the audit. Stripe test-mode provider validation is blocked by missing credentials.

On 2026-12-08, a local live-process integration smoke ran the actual Spring Boot 4.1.3 API and production-token FastAPI service together without HTTP stubs. Java signup/login and manager authorization succeeded; the Java advisory endpoint returned a live Python forecast (`synthetic-rf-v1`, multiplier `1.0856`, `advisory_only=true`). The temporary account was removed and both processes were stopped after the check. A separate unauthenticated FastAPI request had returned HTTP 401 in the earlier smoke.

Python quality checks include Ruff, mypy, `pip check`, and `pip-audit`. Latest local verification: use the results in [the 42-section audit](docs/requirements-audit.md); it separates the most recent passing suite results from checks that remain blocked or unverified. PostgreSQL tests use only the dedicated `staynest_it` database on the isolated local test cluster. No Wallet API database is targeted.

An earlier local four-user, 15-second Locust run completed 253 requests with zero failures. A later four-user, 20-second run completed 391 requests with zero failures across health, recommendations, room allocation and revenue optimization; aggregate p50/p95/p99 were 9/59/87 ms. Allocation p95/p99 were 63/90 ms and revenue optimization p95/p99 were 76/87 ms on this workstation. These are smoke measurements, not production capacity guarantees.

Forecast evaluation used 1,095 seeded synthetic rows (876 training, 219 chronological holdout): model MAE 5.020 and RMSE 6.268; monthly mean baseline MAE 5.839 and RMSE 7.384. This confirms the executable path only, not real-world model quality. Run the evaluation with authorized customer history before drawing business conclusions.

## Docker-free deployment preparation

Native hardened systemd templates are in `deploy/systemd`; environment examples are in `deploy/env`; the TLS reverse-proxy example is `deploy/nginx/staynest.conf.example`. Provision PostgreSQL with TLS, backups/PITR, least privilege, and rehearsed V1–V7 migrations. Deploy Java and Python as separate native services. Store database, JWT, Stripe test, and service-token secrets in a platform secret manager; rotate credentials that existed in Git history. Configure TLS ingress, explicit CORS origin, private Python networking, request limits/timeouts, redacted logs, probes, alerts, and rollback procedures.

Before live payments, test backup restore, migration rollback/recovery, expiry backlog recovery, signed webhook replay, Stripe test-mode checkout/refund reconciliation, and pending-refund alerts. Run Python in advisory/shadow mode against approved historical data with quality/drift monitoring. No production database, Stripe account, cloud platform, or live deployment was accessed from this workspace.

## Security, privacy, and AI boundaries

Never log JWTs, cookies, Stripe signatures, passwords, or payment details. Keep card data in Stripe. Enforce HTTPS, rate-limit public endpoints at ingress, restrict the advisory service to internal networking, and rotate secrets. Risk signals are explainable human-review suggestions and must never automatically deny a guest. Establish retention, deletion, consent, and access policies before importing personal information into analytics.

## Interview preparation

Private interview preparation is saved outside this repository and is not committed.
