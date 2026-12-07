# StayNest Hotel Booking Backend

StayNest contains two separate cooperating services: a Java 21/Spring Boot API that owns accounts, permissions, inventory, booking state, and Stripe operations; and a Python 3.12/FastAPI advisory service for recommendations, demand forecasts, bounded price suggestions, aggregate analytics, and explainable review signals. Private interview preparation is kept outside this repository.

## Project boundary

The repository identity is `Ashutosh601/staynest-hotel-booking-backend`; the working branch is `advanced-backend`. This checkout is separate from Wallet API. No Docker workflow is used. Do not push this branch without explicit approval.

## Services and API contracts

- Java REST API base path: `/api/v1`. OpenAPI UI: `/api/v1/swagger-ui.html`. Health: `/api/v1/actuator/health`.
- Python API: `/api/v1`; OpenAPI at `/openapi.json`, docs at `/docs`, probes at `/api/v1/health/live` and `/api/v1/health/ready`.
- Python endpoints: `POST /api/v1/recommendations`, `/forecasts`, `/prices/suggest`, `/analytics/summary`, `/risk/signals`.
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

Stripe defaults to test mode. Live mode requires `STRIPE_MODE=live`, a matching `sk_live_...` secret, and a webhook signing secret from the deployment secret manager. Verify Stripe test mode first. HTTPS is required in deployment so Secure refresh cookies are sent. Do not put production payment secrets in a developer shell.

### Python

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r services/intelligence/requirements.txt
$env:STAYNEST_SERVICE_TOKEN = '<same shared random token>'
$env:STAYNEST_ENV = 'development'
.\.venv\Scripts\python.exe -m uvicorn staynest_intelligence.api:app --app-dir services/intelligence/src --host 127.0.0.1 --port 8090
```

Set `STAYNEST_ENV=production` in a production deployment. The service refuses production startup without a token. Bind it only to a private interface. The forecaster currently trains on seeded synthetic data and is a demonstrator, not customer-demand evidence. Replace it with approved historical data and a monitored retraining pipeline before operational use.

## Database and lifecycle

Flyway owns the schema; Hibernate validates mappings. New databases run V1 and V2. Existing databases are baselined at version 1 so the additive V2 migration can run without replaying the initial schema. Back up and rehearse on a production-like PostgreSQL copy. Review existing data against NOT VALID constraints, then validate them in a separately scheduled change. Use a least-privilege runtime role and separate migration role.

Reservation dates use `[check-in, check-out)` semantics. Creation locks requested inventory rows and checks every night. Expiration uses PostgreSQL `FOR UPDATE SKIP LOCKED` in a scheduled batch. Stripe events are deduplicated by event ID. Refunds use a provider idempotency key and persist `REFUND_PENDING` before the external call. Monitor and reconcile pending refunds; an operator retry console is not included.

## Verification

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
./mvnw.cmd --batch-mode --no-transfer-progress verify
.\.venv\Scripts\python.exe -m pytest services/intelligence/tests -q --cov=staynest_intelligence
.\.venv\Scripts\python.exe -m ruff check services/intelligence
.\.venv\Scripts\python.exe services/intelligence/scripts/train_forecast.py
```

Java tests use isolated H2 and do not prove PostgreSQL migration compatibility or real Stripe behavior. Python tests use Starlette TestClient over `httpx2`. Verification on this development machine: Java Maven verify passed 5 tests; Python passed 11 tests at 95% statement coverage and Ruff passed. Python live smoke verified readiness, 401 without the required token, and authorized access with the token.

A local four-user, 15-second Locust run completed 253 requests with zero failures. Recommendations averaged 13 ms with p95 29 ms on this development machine. These local figures are not production capacity guarantees.

Forecast evaluation used 1,095 seeded synthetic rows (876 training, 219 chronological holdout): model MAE 5.020 and RMSE 6.268; monthly mean baseline MAE 5.839 and RMSE 7.384. This confirms the executable path only, not real-world model quality. Run the evaluation with authorized customer history before drawing business conclusions.

## Docker-free deployment preparation

Native hardened systemd templates are in `deploy/systemd`. Provision PostgreSQL with TLS, backups/PITR, least privilege, and a rehearsed V1/V2 migration. Deploy Java and Python as separate native services. Store database, JWT, Stripe, and service-token secrets in a platform secret manager; rotate credentials that existed in Git history. Configure TLS ingress, explicit CORS origin, private Python networking, request limits/timeouts, redacted logs, probes, alerts, and rollback procedures.

Before live payments, test backup restore, migration rollback/recovery, expiry backlog recovery, signed webhook replay, Stripe test-mode checkout/refund reconciliation, and pending-refund alerts. Run Python in advisory/shadow mode against approved historical data with quality/drift monitoring. No production database, Stripe account, cloud platform, or live deployment was accessed from this workspace.

## Security, privacy, and AI boundaries

Never log JWTs, cookies, Stripe signatures, passwords, or payment details. Keep card data in Stripe. Enforce HTTPS, rate-limit public endpoints at ingress, restrict the advisory service to internal networking, and rotate secrets. Risk signals are explainable human-review suggestions and must never automatically deny a guest. Establish retention, deletion, consent, and access policies before importing personal information into analytics.

## Interview preparation

Private interview preparation is saved outside this repository and is not committed.
