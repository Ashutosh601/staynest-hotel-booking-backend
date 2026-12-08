# Architecture decision: separate advisory service

Status: Accepted for the advanced-backend branch.

Java remains the source of truth for identity, authorization, booking lifecycle, inventory counts, final pricing, and Stripe operations. The Python service handles bounded advisory calculations and aggregate analysis behind a versioned API. This keeps model iteration independent while limiting the effect of a model or data-quality failure on booking correctness.

The Python service starts without customer data and evaluates its seeded synthetic forecast with a chronological holdout and monthly-mean baseline. It is not production-trained. Promote a model only after evaluating authorized historical data, documenting leakage controls, defining drift/quality alerts, and retaining a safe fallback.

Service authentication is optional for local unit tests but must be configured to a non-empty shared secret and private network boundary in deployed environments. Both services propagate a bounded correlation identifier. Java remains safe if Python is unavailable because it does not delegate authorization or inventory decisions.
