from __future__ import annotations

import os
from datetime import date
from functools import lru_cache
from math import pi
from pathlib import Path

import numpy as np
import pandas as pd
from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from sklearn.ensemble import RandomForestRegressor
from sklearn.metrics import mean_absolute_error, mean_squared_error


class StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class RoomCandidate(StrictModel):
    room_id: str = Field(min_length=1, max_length=100)
    room_type: str = Field(min_length=1, max_length=80)
    city: str = Field(min_length=1, max_length=100)
    nightly_price_minor: int = Field(ge=1, le=100_000_000)
    capacity: int = Field(ge=1, le=100)
    amenities: list[str] = Field(default_factory=list, max_length=50)
    available: bool = True


class GuestPreferences(StrictModel):
    city: str | None = Field(default=None, min_length=1, max_length=100)
    budget_minor: int | None = Field(default=None, ge=1, le=100_000_000)
    guests: int = Field(default=1, ge=1, le=100)
    preferred_amenities: list[str] = Field(default_factory=list, max_length=50)

    @field_validator("preferred_amenities")
    @classmethod
    def normalize_amenities(cls, values: list[str]) -> list[str]:
        return sorted({value.strip().casefold() for value in values if value.strip()})


class RecommendationRequest(StrictModel):
    candidates: list[RoomCandidate] = Field(max_length=500)
    preferences: GuestPreferences
    limit: int = Field(default=20, ge=1, le=50)

    @model_validator(mode="after")
    def reject_duplicate_ids(self) -> RecommendationRequest:
        ids = [item.room_id for item in self.candidates]
        if len(ids) != len(set(ids)):
            raise ValueError("candidate room_id values must be unique")
        return self


class RankedRoom(StrictModel):
    room_id: str
    score: float = Field(ge=0, le=1)
    reasons: list[str]


class RecommendationResponse(StrictModel):
    model_version: str = "content-v1"
    results: list[RankedRoom]


class ForecastRequest(StrictModel):
    target_date: date
    lead_time_days: int = Field(default=30, ge=0, le=730)
    occupancy_rate: float = Field(default=0.5, ge=0, le=1)


class ForecastResponse(StrictModel):
    target_date: date
    predicted_bookings: float = Field(ge=0)
    model_version: str
    forecast_horizon_days: int = Field(ge=0)
    fallback: bool
    reasons: list[str]


class PriceSuggestionRequest(ForecastRequest):
    pass


class PriceSuggestionResponse(StrictModel):
    multiplier: float = Field(ge=0.8, le=1.5)
    model_version: str
    advisory_only: bool = True
    reasons: list[str]


class BookingRecord(StrictModel):
    booking_date: date
    check_in: date
    check_out: date
    status: str
    gross_amount_minor: int = Field(ge=0)
    settled_amount_minor: int = Field(default=0, ge=0)
    refunded_amount_minor: int = Field(default=0, ge=0)
    search_sessions: int | None = Field(default=None, ge=0)
    available_room_nights: int | None = Field(default=None, ge=0)
    occupied_room_nights: int | None = Field(default=None, ge=0)

    @model_validator(mode="after")
    def valid_dates_and_amounts(self) -> BookingRecord:
        if self.check_out <= self.check_in:
            raise ValueError("check_out must be after check_in")
        if self.refunded_amount_minor > self.settled_amount_minor:
            raise ValueError("refunds cannot exceed settled payments")
        return self


class AnalyticsRequest(StrictModel):
    records: list[BookingRecord] = Field(max_length=100_000)


class AnalyticsResponse(StrictModel):
    booking_count: int
    cancellation_rate: float
    gross_booking_value_minor: int
    settled_payments_minor: int
    refunds_minor: int
    net_settled_minor: int
    booking_conversion_rate: float | None
    occupancy_rate: float | None
    demand_by_checkin_month: dict[str, int]
    definitions: dict[str, str]


class RiskSubject(StrictModel):
    subject_key: str = Field(min_length=1, max_length=128)
    bookings_last_30d: int = Field(ge=0, le=10_000)
    cancellations_last_90d: int = Field(ge=0, le=10_000)
    bookings_last_90d: int = Field(ge=0, le=10_000)

    @model_validator(mode="after")
    def cancellations_within_bookings(self) -> RiskSubject:
        if self.cancellations_last_90d > self.bookings_last_90d:
            raise ValueError("cancellations cannot exceed bookings")
        return self


class RiskRequest(StrictModel):
    subjects: list[RiskSubject] = Field(max_length=10_000)


class RiskSignal(StrictModel):
    subject_key: str
    review_recommended: bool
    score: float = Field(ge=0, le=1)
    reasons: list[str]
    advisory_only: bool = True


class RiskResponse(StrictModel):
    model_version: str = "rules-v1"
    signals: list[RiskSignal]


def rank_rooms(request: RecommendationRequest) -> RecommendationResponse:
    prefs = request.preferences
    ranked: list[tuple[float, str, RankedRoom]] = []
    for room in request.candidates:
        if not room.available or room.capacity < prefs.guests:
            continue
        score = 0.0
        reasons = ["Available for the requested party size"]
        if prefs.city:
            if room.city.casefold() != prefs.city.casefold():
                continue
            score += 0.35
            reasons.append("Matches your requested location")
        else:
            score += 0.15
        if prefs.budget_minor is None:
            score += 0.15
        elif room.nightly_price_minor <= prefs.budget_minor:
            score += 0.30
            reasons.append("Within your nightly budget")
        else:
            continue
        room_amenities = {value.strip().casefold() for value in room.amenities}
        if prefs.preferred_amenities:
            matched = sorted(room_amenities.intersection(prefs.preferred_amenities))
            score += 0.35 * len(matched) / len(prefs.preferred_amenities)
            if matched:
                reasons.append("Includes preferred amenities: " + ", ".join(matched))
        else:
            score += 0.35
        if room.capacity > prefs.guests:
            reasons.append("Has space for additional guests")
        item = RankedRoom(room_id=room.room_id, score=round(min(score, 1.0), 6), reasons=reasons)
        ranked.append((-item.score, room.room_id, item))
    ranked.sort(key=lambda entry: (entry[0], entry[1]))
    return RecommendationResponse(results=[entry[2] for entry in ranked[: request.limit]])


def synthetic_history(days: int = 1095, seed: int = 42) -> pd.DataFrame:
    """Build seeded synthetic daily history; it does not represent customer demand."""
    rng = np.random.default_rng(seed)
    dates = pd.date_range(end=pd.Timestamp("2025-12-31"), periods=days, freq="D")
    month, dow = dates.month.to_numpy(), dates.day_of_week.to_numpy()
    lead = rng.integers(0, 181, size=days)
    occupancy = rng.uniform(0.15, 0.95, size=days)
    seasonal = 20 + 8 * np.sin(2 * pi * (month - 1) / 12)
    weekend = np.where(dow >= 4, 5, 0)
    trend = np.arange(days) * 0.005
    expected = seasonal + weekend + 15 * occupancy + 0.04 * (90 - np.minimum(lead, 90)) + trend
    bookings = np.maximum(0, rng.poisson(np.maximum(expected, 1))).astype(float)
    return pd.DataFrame(
        {
            "date": dates,
            "month": month,
            "day_of_week": dow,
            "lead_time_days": lead,
            "occupancy_rate": occupancy,
            "bookings": bookings,
        }
    )


def load_history_csv(path: str | Path) -> pd.DataFrame:
    """Load aggregated, non-personal daily demand data from an operator-managed CSV."""
    frame = pd.read_csv(path)
    required = {"date", "lead_time_days", "occupancy_rate", "bookings"}
    missing = required - set(frame.columns)
    if missing:
        raise ValueError(f"forecast CSV is missing columns: {', '.join(sorted(missing))}")
    frame = frame[list(sorted(required))].copy()
    frame["date"] = pd.to_datetime(frame["date"], errors="coerce", utc=True).dt.tz_localize(None)
    for column in ("lead_time_days", "occupancy_rate", "bookings"):
        frame[column] = pd.to_numeric(frame[column], errors="coerce")
    numeric = frame[["lead_time_days", "occupancy_rate", "bookings"]].to_numpy(dtype=float)
    if frame["date"].isna().any() or not np.isfinite(numeric).all():
        raise ValueError("forecast CSV must contain finite values and valid ISO dates")
    if frame["date"].duplicated().any():
        raise ValueError("forecast CSV must contain one observation per date")
    if (frame["lead_time_days"] < 0).any() or (frame["lead_time_days"] > 730).any():
        raise ValueError("lead_time_days must be between 0 and 730")
    if ((frame["occupancy_rate"] < 0) | (frame["occupancy_rate"] > 1)).any():
        raise ValueError("occupancy_rate must be between 0 and 1")
    if (frame["bookings"] < 0).any():
        raise ValueError("bookings cannot be negative")
    frame["month"] = frame["date"].dt.month
    frame["day_of_week"] = frame["date"].dt.day_of_week
    return frame.sort_values("date").reset_index(drop=True)


class ForecastEngine:
    def __init__(
        self,
        history: pd.DataFrame | None = None,
        seed: int = 42,
        provenance: str | None = None,
    ) -> None:
        synthetic = history is None
        self.history = (history if history is not None else synthetic_history(seed=seed)).copy()
        self.history = self.history.sort_values("date").reset_index(drop=True)
        required = {"date", "month", "day_of_week", "lead_time_days", "occupancy_rate", "bookings"}
        missing = required - set(self.history.columns)
        if missing:
            raise ValueError(f"forecast history is missing columns: {', '.join(sorted(missing))}")
        if self.history["date"].duplicated().any():
            raise ValueError("forecast history must contain one observation per date")
        self.provenance = provenance or (
            "synthetic seeded data; not customer history"
            if synthetic
            else "provided aggregated history"
        )
        self.model_version = (
            "synthetic-rf-v1" if self.provenance.startswith("synthetic") else "history-rf-v1"
        )
        if len(self.history) < 30:
            raise ValueError("at least 30 dated observations are required")
        split_at = max(1, int(len(self.history) * 0.8))
        self.train, self.test = (
            self.history.iloc[:split_at].copy(),
            self.history.iloc[split_at:].copy(),
        )
        if self.test.empty:
            raise ValueError("chronological evaluation set is empty")
        self.features = ["month", "day_of_week", "lead_time_days", "occupancy_rate"]
        self.model = RandomForestRegressor(
            n_estimators=160, max_depth=8, min_samples_leaf=3, random_state=seed, n_jobs=1
        )
        self.model.fit(self.train[self.features], self.train["bookings"])
        prediction = self.model.predict(self.test[self.features])
        baseline_map = self.train.groupby("month")["bookings"].mean()
        baseline = self.test["month"].map(baseline_map).fillna(self.train["bookings"].mean())
        self.metrics = {
            "rows": int(len(self.history)),
            "train_rows": int(len(self.train)),
            "test_rows": int(len(self.test)),
            "cutoff": str(self.test["date"].min().date()),
            "seed": seed,
            "model_mae": float(mean_absolute_error(self.test["bookings"], prediction)),
            "model_rmse": float(mean_squared_error(self.test["bookings"], prediction) ** 0.5),
            "baseline_mae": float(mean_absolute_error(self.test["bookings"], baseline)),
            "baseline_rmse": float(mean_squared_error(self.test["bookings"], baseline) ** 0.5),
            "provenance": self.provenance,
        }
        self.baseline_by_month = baseline_map.to_dict()

    def predict(self, target: date, lead_time: int, occupancy_rate: float) -> tuple[float, bool]:
        if target.month not in self.baseline_by_month:
            return float(self.train["bookings"].mean()), True
        row = pd.DataFrame(
            [
                {
                    "month": target.month,
                    "day_of_week": target.weekday(),
                    "lead_time_days": lead_time,
                    "occupancy_rate": occupancy_rate,
                }
            ]
        )
        return max(0.0, float(self.model.predict(row[self.features])[0])), False


@lru_cache(maxsize=1)
def get_forecaster() -> ForecastEngine:
    data_path = os.getenv("STAYNEST_FORECAST_DATA_PATH", "").strip()
    if data_path:
        path = Path(data_path)
        return ForecastEngine(
            load_history_csv(path), provenance=f"operator-managed aggregate CSV: {path.name}"
        )
    return ForecastEngine()


def forecast(request: ForecastRequest) -> ForecastResponse:
    prediction, fallback = get_forecaster().predict(
        request.target_date, request.lead_time_days, request.occupancy_rate
    )
    reasons = [
        "Uses date, lead-time and supplied occupancy features",
        f"Training provenance: {get_forecaster().provenance}",
    ]
    if fallback:
        reasons.append("Model unavailable; historical baseline used")
    return ForecastResponse(
        target_date=request.target_date,
        predicted_bookings=round(prediction, 3),
        model_version=get_forecaster().model_version if not fallback else "monthly-baseline-v1",
        forecast_horizon_days=request.lead_time_days,
        fallback=fallback,
        reasons=reasons,
    )


def suggest_price(request: PriceSuggestionRequest) -> PriceSuggestionResponse:
    result = forecast(request)
    average = max(float(get_forecaster().train["bookings"].mean()), 1.0)
    raw = 0.9 + 0.25 * request.occupancy_rate + 0.15 * (result.predicted_bookings / average - 1.0)
    return PriceSuggestionResponse(
        multiplier=round(min(1.5, max(0.8, raw)), 4),
        model_version=result.model_version,
        reasons=[
            "Bounded advisory multiplier from forecast and occupancy",
            "Java remains responsible for final prices and rounding",
        ],
    )


def summarize(records: list[BookingRecord]) -> AnalyticsResponse:
    frame = pd.DataFrame([record.model_dump() for record in records])
    definitions = {
        "gross_booking_value": (
            "Gross value of non-cancelled booking records; not a payment measure."
        ),
        "settled_payments": "Settled amounts before refunds.",
        "net_settled": "Settled amounts minus recorded refunds.",
        "cancellation_rate": "Cancelled booking records divided by all booking records.",
        "occupancy_rate": "Supplied occupied room nights divided by available room nights.",
        "conversion_rate": "Booking records divided by supplied search sessions when available.",
    }
    if frame.empty:
        return AnalyticsResponse(
            booking_count=0,
            cancellation_rate=0,
            gross_booking_value_minor=0,
            settled_payments_minor=0,
            refunds_minor=0,
            net_settled_minor=0,
            booking_conversion_rate=None,
            occupancy_rate=None,
            demand_by_checkin_month={},
            definitions=definitions,
        )
    cancelled_mask = frame["status"].str.casefold().eq("cancelled")
    active = frame[~cancelled_mask]
    bookings, cancelled = len(frame), int(cancelled_mask.sum())
    search_total = frame["search_sessions"].dropna().sum()
    conversion = (
        None
        if frame["search_sessions"].isna().all() or search_total == 0
        else bookings / int(search_total)
    )
    available = frame["available_room_nights"].dropna().sum()
    occupancy = None
    if not frame["available_room_nights"].isna().all() and available > 0:
        occupancy = float(frame["occupied_room_nights"].fillna(0).sum() / available)
    months = (
        frame.assign(month=frame["check_in"].astype(str).str.slice(0, 7)).groupby("month").size()
    )
    settled, refunds = (
        int(frame["settled_amount_minor"].sum()),
        int(frame["refunded_amount_minor"].sum()),
    )
    return AnalyticsResponse(
        booking_count=bookings,
        cancellation_rate=round(cancelled / bookings, 6),
        gross_booking_value_minor=int(active["gross_amount_minor"].sum()),
        settled_payments_minor=settled,
        refunds_minor=refunds,
        net_settled_minor=settled - refunds,
        booking_conversion_rate=round(conversion, 6) if conversion is not None else None,
        occupancy_rate=round(occupancy, 6) if occupancy is not None else None,
        demand_by_checkin_month={str(key): int(value) for key, value in months.items()},
        definitions=definitions,
    )


def risk_signals(subjects: list[RiskSubject]) -> list[RiskSignal]:
    output = []
    for subject in subjects:
        reasons, score = [], 0.0
        if subject.bookings_last_30d >= 8:
            reasons.append("Unusually high booking frequency in the last 30 days")
            score += 0.55
        rate = (
            subject.cancellations_last_90d / subject.bookings_last_90d
            if subject.bookings_last_90d
            else 0
        )
        if subject.bookings_last_90d >= 4 and rate >= 0.75:
            reasons.append("Repeated cancellations in the last 90 days")
            score += 0.45
        output.append(
            RiskSignal(
                subject_key=subject.subject_key,
                review_recommended=bool(reasons),
                score=round(min(score, 1), 3),
                reasons=reasons,
            )
        )
    return output
