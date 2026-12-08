from __future__ import annotations

import hmac
import os
import re
import uuid
from collections.abc import Awaitable, Callable

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.responses import Response

from staynest_intelligence.domain import (
    AnalyticsRequest,
    AnalyticsResponse,
    ForecastRequest,
    ForecastResponse,
    PriceSuggestionRequest,
    PriceSuggestionResponse,
    RecommendationRequest,
    RecommendationResponse,
    RiskRequest,
    RiskResponse,
    forecast,
    rank_rooms,
    risk_signals,
    suggest_price,
    summarize,
)
from staynest_intelligence.optimization import (
    RevenueOptimizationRequest,
    RevenueOptimizationResponse,
    RoomAllocationRequest,
    RoomAllocationResponse,
    allocate_rooms,
    optimize_revenue,
)

app = FastAPI(
    title="StayNest Intelligence Advisory API",
    version="1.0.0",
    description=(
        "Advisory recommendations, forecasts, analytics and review signals. "
        "Java remains authoritative for permissions, inventory, payments and final prices."
    ),
    docs_url="/docs",
    openapi_url="/openapi.json",
)
_TOKEN = os.getenv("STAYNEST_SERVICE_TOKEN", "")
if os.getenv("STAYNEST_ENV", "development").casefold() == "production" and not _TOKEN:
    raise RuntimeError("STAYNEST_SERVICE_TOKEN is required in production")
_CORRELATION_PATTERN = re.compile(r"^[A-Za-z0-9._:-]{1,128}$")


@app.middleware("http")
async def correlation_id(
    request: Request, call_next: Callable[[Request], Awaitable[Response]]
) -> Response:
    incoming = request.headers.get("X-Correlation-ID", "")
    identifier = incoming if _CORRELATION_PATTERN.fullmatch(incoming) else str(uuid.uuid4())
    response = await call_next(request)
    response.headers["X-Correlation-ID"] = identifier
    return response


async def require_service_token(
    x_service_token: str | None = Header(default=None, alias="X-Service-Token"),
) -> None:
    if _TOKEN and (x_service_token is None or not hmac.compare_digest(x_service_token, _TOKEN)):
        raise HTTPException(status_code=401, detail="Service authentication failed")


@app.exception_handler(RequestValidationError)
async def validation_error_handler(_: Request, exc: RequestValidationError) -> JSONResponse:
    return JSONResponse(
        status_code=422,
        content={"error": {"code": "VALIDATION_ERROR", "message": "Request validation failed"}},
    )


@app.exception_handler(HTTPException)
async def http_error_handler(_: Request, exc: HTTPException) -> JSONResponse:
    return JSONResponse(
        status_code=exc.status_code,
        headers=exc.headers,
        content={"error": {"code": "SERVICE_ERROR", "message": str(exc.detail)}},
    )


@app.get("/api/v1/health/live", tags=["health"])
async def liveness() -> dict[str, str]:
    return {"status": "UP"}


@app.get("/api/v1/health/ready", tags=["health"])
async def readiness() -> dict[str, str]:
    return {"status": "READY", "service": "staynest-intelligence", "model": "lazy-loaded"}


@app.post(
    "/api/v1/recommendations",
    response_model=RecommendationResponse,
    dependencies=[Depends(require_service_token)],
    tags=["advisory"],
)
async def recommendations(payload: RecommendationRequest) -> RecommendationResponse:
    return rank_rooms(payload)


@app.post(
    "/api/v1/forecasts",
    response_model=ForecastResponse,
    dependencies=[Depends(require_service_token)],
    tags=["advisory"],
)
async def forecasts(payload: ForecastRequest) -> ForecastResponse:
    return forecast(payload)


@app.post(
    "/api/v1/prices/suggest",
    response_model=PriceSuggestionResponse,
    dependencies=[Depends(require_service_token)],
    tags=["advisory"],
)
async def price_suggestions(payload: PriceSuggestionRequest) -> PriceSuggestionResponse:
    return suggest_price(payload)


@app.post(
    "/api/v1/analytics/summary",
    response_model=AnalyticsResponse,
    dependencies=[Depends(require_service_token)],
    tags=["internal analytics"],
)
async def analytics(payload: AnalyticsRequest) -> AnalyticsResponse:
    return summarize(payload.records)


@app.post(
    "/api/v1/risk/signals",
    response_model=RiskResponse,
    dependencies=[Depends(require_service_token)],
    tags=["internal analytics"],
)
async def risk(payload: RiskRequest) -> RiskResponse:
    return RiskResponse(signals=risk_signals(payload.subjects))


@app.post(
    "/api/v1/optimization/allocate",
    response_model=RoomAllocationResponse,
    dependencies=[Depends(require_service_token)],
    tags=["internal optimization"],
)
async def allocation(payload: RoomAllocationRequest) -> RoomAllocationResponse:
    return allocate_rooms(payload)


@app.post(
    "/api/v1/optimization/revenue",
    response_model=RevenueOptimizationResponse,
    dependencies=[Depends(require_service_token)],
    tags=["internal optimization"],
)
async def revenue_optimization(payload: RevenueOptimizationRequest) -> RevenueOptimizationResponse:
    return optimize_revenue(payload)
