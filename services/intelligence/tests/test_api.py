from datetime import date

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from staynest_intelligence import api
from staynest_intelligence.api import app
from staynest_intelligence.domain import (
    BookingRecord,
    ForecastEngine,
    GuestPreferences,
    RecommendationRequest,
    RiskSubject,
    RoomCandidate,
    rank_rooms,
    risk_signals,
    summarize,
    synthetic_history,
)

client = TestClient(app)


def room(room_id: str = "a", **changes):
    data = dict(
        room_id=room_id,
        room_type="suite",
        city="Pune",
        nightly_price_minor=9000,
        capacity=2,
        amenities=["wifi", "pool"],
        available=True,
    )
    data.update(changes)
    return data


def test_health_openapi_and_correlation_id():
    response = client.get("/api/v1/health/live", headers={"X-Correlation-ID": "trace-123"})
    assert response.json()["status"] == "UP"
    assert response.headers["X-Correlation-ID"] == "trace-123"
    assert "/api/v1/recommendations" in client.get("/openapi.json").json()["paths"]


def test_invalid_schema_returns_consistent_error():
    response = client.post(
        "/api/v1/recommendations", json={"candidates": [], "preferences": {"guests": 0}}
    )
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "VALIDATION_ERROR"


def test_recommendations_rank_ties_deterministically_and_explain():
    request = RecommendationRequest(
        candidates=[
            RoomCandidate(**room("z")),
            RoomCandidate(**room("a")),
            RoomCandidate(**room("hidden", available=False)),
            RoomCandidate(**room("small", capacity=1)),
        ],
        preferences=GuestPreferences(city="Pune", budget_minor=10_000, guests=2),
    )
    response = rank_rooms(request)
    assert [item.room_id for item in response.results] == ["a", "z"]
    assert response.results[0].score == response.results[1].score
    assert "Matches your requested location" in response.results[0].reasons
    assert rank_rooms(request) == response


def test_empty_candidates_and_duplicate_ids():
    assert (
        rank_rooms(RecommendationRequest(candidates=[], preferences=GuestPreferences())).results
        == []
    )
    with pytest.raises(ValidationError, match="unique"):
        RecommendationRequest(
            candidates=[RoomCandidate(**room("same")), RoomCandidate(**room("same"))],
            preferences=GuestPreferences(),
        )


def test_budget_capacity_location_and_limit():
    request = RecommendationRequest(
        candidates=[
            RoomCandidate(**room("ok", nightly_price_minor=10_000)),
            RoomCandidate(**room("costly", nightly_price_minor=10_001)),
            RoomCandidate(**room("elsewhere", city="Delhi")),
        ],
        preferences=GuestPreferences(city="Pune", budget_minor=10_000, guests=2),
        limit=1,
    )
    assert [item.room_id for item in rank_rooms(request).results] == ["ok"]


def test_chronological_split_and_seeded_training_are_reproducible():
    left, right = synthetic_history(400, 7), synthetic_history(400, 7)
    assert left.equals(right)
    first, second = ForecastEngine(left, 7), ForecastEngine(right, 7)
    assert first.train.date.max() < first.test.date.min()
    assert first.metrics == second.metrics
    assert first.metrics["train_rows"] + first.metrics["test_rows"] == 400
    assert first.metrics["model_mae"] >= 0 and first.metrics["baseline_mae"] >= 0


def test_forecast_and_price_are_bounded():
    payload = {"target_date": "2027-06-01", "lead_time_days": 30, "occupancy_rate": 0.8}
    assert client.post("/api/v1/forecasts", json=payload).json()["predicted_bookings"] >= 0
    result = client.post("/api/v1/prices/suggest", json=payload).json()
    assert 0.8 <= result["multiplier"] <= 1.5
    assert result["advisory_only"]


def test_analytics_separates_gross_settled_refunds_and_occupancy():
    records = [
        BookingRecord(
            booking_date=date(2026, 1, 1),
            check_in=date(2026, 2, 1),
            check_out=date(2026, 2, 3),
            status="CONFIRMED",
            gross_amount_minor=20_000,
            settled_amount_minor=20_000,
            refunded_amount_minor=5_000,
            search_sessions=100,
            available_room_nights=10,
            occupied_room_nights=4,
        ),
        BookingRecord(
            booking_date=date(2026, 1, 2),
            check_in=date(2026, 2, 2),
            check_out=date(2026, 2, 4),
            status="CANCELLED",
            gross_amount_minor=10_000,
            search_sessions=100,
            available_room_nights=10,
            occupied_room_nights=0,
        ),
    ]
    result = summarize(records)
    assert (
        result.gross_booking_value_minor,
        result.settled_payments_minor,
        result.refunds_minor,
        result.net_settled_minor,
    ) == (20_000, 20_000, 5_000, 15_000)
    assert result.cancellation_rate == 0.5 and result.booking_conversion_rate == 0.01
    assert result.occupancy_rate == 0.2 and result.demand_by_checkin_month == {"2026-02": 2}


def test_analytics_empty_and_invalid_records():
    assert summarize([]).booking_conversion_rate is None
    with pytest.raises(ValidationError):
        BookingRecord(
            booking_date=date.today(),
            check_in=date(2026, 1, 3),
            check_out=date(2026, 1, 3),
            status="CONFIRMED",
            gross_amount_minor=1,
        )
    with pytest.raises(ValidationError, match="refunds"):
        BookingRecord(
            booking_date=date.today(),
            check_in=date(2026, 1, 3),
            check_out=date(2026, 1, 4),
            status="CONFIRMED",
            gross_amount_minor=1,
            settled_amount_minor=1,
            refunded_amount_minor=2,
        )


def test_risk_signals_advisory_and_validation():
    signals = risk_signals(
        [
            RiskSubject(
                subject_key="agg-1",
                bookings_last_30d=9,
                cancellations_last_90d=3,
                bookings_last_90d=4,
            )
        ]
    )
    assert signals[0].review_recommended and signals[0].advisory_only and signals[0].score == 1
    with pytest.raises(ValidationError):
        RiskSubject(
            subject_key="x", bookings_last_30d=0, cancellations_last_90d=2, bookings_last_90d=1
        )


def test_service_authentication_failure():
    previous = api._TOKEN
    api._TOKEN = "expected-secret"
    try:
        assert (
            TestClient(app).post("/api/v1/risk/signals", json={"subjects": []}).status_code == 401
        )
        assert (
            TestClient(app)
            .post(
                "/api/v1/risk/signals",
                headers={"X-Service-Token": "expected-secret"},
                json={"subjects": []},
            )
            .status_code
            == 200
        )
    finally:
        api._TOKEN = previous
