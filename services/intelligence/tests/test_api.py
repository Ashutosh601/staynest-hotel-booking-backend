import random
from datetime import date
from itertools import product as cartesian_product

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
    get_forecaster,
    load_history_csv,
    rank_rooms,
    risk_signals,
    summarize,
    synthetic_history,
)
from staynest_intelligence.optimization import (
    RevenueOptimizationRequest,
    RoomAllocationRequest,
    allocate_rooms,
    optimize_revenue,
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


def test_operator_aggregate_csv_forecast_validation_and_provenance(tmp_path):
    history = synthetic_history(60, 17)
    path = tmp_path / "aggregate.csv"
    history[["date", "lead_time_days", "occupancy_rate", "bookings"]].to_csv(path, index=False)
    loaded = load_history_csv(path)
    engine = ForecastEngine(loaded, provenance="operator-managed aggregate CSV")
    assert engine.model_version == "history-rf-v1"
    assert engine.metrics["provenance"] == "operator-managed aggregate CSV"
    assert engine.train.date.max() < engine.test.date.min()

    history.loc[1, "date"] = history.loc[0, "date"]
    history[["date", "lead_time_days", "occupancy_rate", "bookings"]].to_csv(path, index=False)
    with pytest.raises(ValueError, match="one observation per date"):
        load_history_csv(path)


def test_configured_aggregate_csv_is_used_by_live_forecast_api(tmp_path, monkeypatch):
    history = synthetic_history(80, 21)
    path = tmp_path / "demand.csv"
    history[["date", "lead_time_days", "occupancy_rate", "bookings"]].to_csv(path, index=False)
    monkeypatch.setenv("STAYNEST_FORECAST_DATA_PATH", str(path))
    get_forecaster.cache_clear()
    try:
        result = client.post("/api/v1/forecasts", json={"target_date": "2025-10-01"})
        assert result.status_code == 200
        assert result.json()["model_version"] == "history-rf-v1"
        assert any(
            "operator-managed aggregate CSV" in reason for reason in result.json()["reasons"]
        )
    finally:
        get_forecaster.cache_clear()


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


def test_integer_room_allocation_meets_capacity_and_minimizes_cost():
    request = RoomAllocationRequest(
        guests=4,
        max_rooms=2,
        room_types=[
            {
                "room_type": "family",
                "unit_price_minor": 260,
                "available_rooms": 2,
                "capacity_per_room": 4,
            },
            {
                "room_type": "standard",
                "unit_price_minor": 100,
                "available_rooms": 4,
                "capacity_per_room": 2,
            },
        ],
    )
    result = allocate_rooms(request)
    assert result.feasible and result.total_capacity >= 4 and result.total_rooms <= 2
    assert result.total_cost_minor == 200
    assert [(line.room_type, line.rooms) for line in result.allocations] == [("standard", 2)]


def test_room_allocation_reports_infeasible_and_rejects_duplicate_types():
    result = allocate_rooms(
        RoomAllocationRequest(
            guests=9,
            max_rooms=2,
            room_types=[
                {
                    "room_type": "small",
                    "unit_price_minor": 100,
                    "available_rooms": 4,
                    "capacity_per_room": 4,
                }
            ],
        )
    )
    assert not result.feasible and result.total_cost_minor == 0
    with pytest.raises(ValidationError, match="unique"):
        RoomAllocationRequest(
            guests=1,
            max_rooms=1,
            room_types=[
                {
                    "room_type": "same",
                    "unit_price_minor": 100,
                    "available_rooms": 1,
                    "capacity_per_room": 1,
                },
                {
                    "room_type": "same",
                    "unit_price_minor": 200,
                    "available_rooms": 1,
                    "capacity_per_room": 1,
                },
            ],
        )


def test_integer_revenue_optimization_selects_price_tier_and_caps_inventory():
    request = RevenueOptimizationRequest(
        products=[
            {
                "room_type": "standard",
                "capacity": 10,
                "price_options": [
                    {"price_minor": 100, "demand_units": 10},
                    {"price_minor": 150, "demand_units": 5},
                ],
            },
            {
                "room_type": "suite",
                "capacity": 3,
                "price_options": [
                    {"price_minor": 300, "demand_units": 2},
                    {"price_minor": 400, "demand_units": 8},
                ],
            },
        ]
    )
    result = optimize_revenue(request)
    assert result.total_revenue_minor == 2200
    assert [(item.selected_price_minor, item.units_sold) for item in result.products] == [
        (100, 10),
        (400, 3),
    ]


def test_optimization_objectives_match_independent_exhaustive_oracles():
    rng = random.Random(80542)
    for _ in range(25):
        rooms = [
            {
                "room_type": f"type-{index}",
                "unit_price_minor": rng.randint(20, 200),
                "available_rooms": rng.randint(0, 3),
                "capacity_per_room": rng.randint(1, 4),
            }
            for index in range(3)
        ]
        guests, max_rooms = rng.randint(1, 9), rng.randint(1, 5)
        candidate_costs = []
        choices = (range(room["available_rooms"] + 1) for room in rooms)
        for quantities in cartesian_product(*choices):
            cost = sum(
                quantity * room["unit_price_minor"]
                for quantity, room in zip(quantities, rooms)
            )
            capacity = sum(
                quantity * room["capacity_per_room"]
                for quantity, room in zip(quantities, rooms)
            )
            if sum(quantities) <= max_rooms and capacity >= guests:
                candidate_costs.append(cost)
        result = allocate_rooms(
            RoomAllocationRequest(guests=guests, max_rooms=max_rooms, room_types=rooms)
        )
        assert result.feasible == bool(candidate_costs)
        if candidate_costs:
            assert result.total_cost_minor == min(candidate_costs)

        products = []
        for index in range(2):
            prices = rng.sample(range(20, 301), 2)
            products.append({
                "room_type": f"product-{index}",
                "capacity": rng.randint(0, 4),
                "price_options": [
                    {"price_minor": prices[0], "demand_units": rng.randint(0, 4)},
                    {"price_minor": prices[1], "demand_units": rng.randint(0, 4)},
                ],
            })
        expected_revenue = sum(
            max(
                option["price_minor"] * min(product["capacity"], option["demand_units"])
                for option in product["price_options"]
            )
            for product in products
        )
        actual = optimize_revenue(RevenueOptimizationRequest(products=products))
        assert actual.total_revenue_minor == expected_revenue


def test_optimization_api_endpoints_are_token_protected_and_validate_inputs():
    previous = api._TOKEN
    api._TOKEN = "optimization-secret"
    try:
        payload = {
            "guests": 2,
            "max_rooms": 1,
            "room_types": [
                {
                    "room_type": "standard",
                    "unit_price_minor": 100,
                    "available_rooms": 2,
                    "capacity_per_room": 2,
                }
            ],
        }
        assert client.post("/api/v1/optimization/allocate", json=payload).status_code == 401
        response = client.post(
            "/api/v1/optimization/allocate",
            headers={"X-Service-Token": "optimization-secret"},
            json=payload,
        )
        assert response.status_code == 200 and response.json()["feasible"]
        assert (
            client.post(
                "/api/v1/optimization/allocate",
                headers={"X-Service-Token": "optimization-secret"},
                json={**payload, "unknown": True},
            ).status_code
            == 422
        )
        infeasible = client.post(
            "/api/v1/optimization/allocate",
            headers={"X-Service-Token": "optimization-secret"},
            json={
                "guests": 9,
                "max_rooms": 2,
                "room_types": [
                    {
                        "room_type": "small",
                        "unit_price_minor": 100,
                        "available_rooms": 2,
                        "capacity_per_room": 4,
                    }
                ],
            },
        )
        assert infeasible.status_code == 200 and not infeasible.json()["feasible"]

        revenue_payload = {
            "products": [
                {
                    "room_type": "standard",
                    "capacity": 2,
                    "price_options": [
                        {"price_minor": 100, "demand_units": 2},
                        {"price_minor": 150, "demand_units": 1},
                    ],
                }
            ]
        }
        assert client.post("/api/v1/optimization/revenue", json=revenue_payload).status_code == 401
        revenue = client.post(
            "/api/v1/optimization/revenue",
            headers={"X-Service-Token": "optimization-secret"},
            json=revenue_payload,
        )
        assert revenue.status_code == 200 and revenue.json()["total_revenue_minor"] == 200
    finally:
        api._TOKEN = previous
