from __future__ import annotations

from math import inf

import numpy as np
from pydantic import Field, model_validator
from scipy.optimize import Bounds, LinearConstraint, milp
from scipy.sparse import lil_matrix

from staynest_intelligence.domain import StrictModel


class AllocationRoomType(StrictModel):
    room_type: str = Field(min_length=1, max_length=80)
    unit_price_minor: int = Field(ge=1, le=100_000_000)
    available_rooms: int = Field(ge=0, le=500)
    capacity_per_room: int = Field(ge=1, le=100)


class RoomAllocationRequest(StrictModel):
    guests: int = Field(ge=1, le=5000)
    max_rooms: int = Field(ge=1, le=500)
    room_types: list[AllocationRoomType] = Field(min_length=1, max_length=50)

    @model_validator(mode="after")
    def unique_room_types(self) -> RoomAllocationRequest:
        names = [item.room_type for item in self.room_types]
        if len(names) != len(set(names)):
            raise ValueError("room_type values must be unique")
        return self


class RoomAllocationLine(StrictModel):
    room_type: str
    rooms: int = Field(ge=0)
    capacity: int = Field(ge=0)
    cost_minor: int = Field(ge=0)


class RoomAllocationResponse(StrictModel):
    feasible: bool
    allocations: list[RoomAllocationLine]
    total_rooms: int = Field(ge=0)
    total_capacity: int = Field(ge=0)
    total_cost_minor: int = Field(ge=0)
    solver: str = "scipy-milp"
    model_version: str = "allocation-milp-v1"
    reasons: list[str]


class RevenuePriceOption(StrictModel):
    price_minor: int = Field(ge=1, le=100_000_000)
    demand_units: int = Field(ge=0, le=500)


class RevenueProduct(StrictModel):
    room_type: str = Field(min_length=1, max_length=80)
    capacity: int = Field(ge=0, le=500)
    price_options: list[RevenuePriceOption] = Field(min_length=1, max_length=20)

    @model_validator(mode="after")
    def unique_prices(self) -> RevenueProduct:
        prices = [option.price_minor for option in self.price_options]
        if len(prices) != len(set(prices)):
            raise ValueError("price options must have unique prices per room type")
        return self


class RevenueOptimizationRequest(StrictModel):
    products: list[RevenueProduct] = Field(min_length=1, max_length=50)

    @model_validator(mode="after")
    def unique_products(self) -> RevenueOptimizationRequest:
        names = [item.room_type for item in self.products]
        if len(names) != len(set(names)):
            raise ValueError("room_type values must be unique")
        return self


class RevenueProductResult(StrictModel):
    room_type: str
    selected_price_minor: int | None
    units_sold: int = Field(ge=0)
    revenue_minor: int = Field(ge=0)


class RevenueOptimizationResponse(StrictModel):
    products: list[RevenueProductResult]
    total_revenue_minor: int = Field(ge=0)
    solver: str = "scipy-milp"
    model_version: str = "revenue-milp-v1"
    reasons: list[str]


class OptimizationSolverError(RuntimeError):
    pass


def allocate_rooms(request: RoomAllocationRequest) -> RoomAllocationResponse:
    rooms = sorted(request.room_types, key=lambda item: item.room_type.casefold())
    count = len(rooms)
    objective = np.array([item.unit_price_minor for item in rooms], dtype=float)
    matrix = np.zeros((2, count), dtype=float)
    matrix[0, :] = [item.capacity_per_room for item in rooms]
    matrix[1, :] = 1.0
    bounds = Bounds(
        np.zeros(count), np.array([item.available_rooms for item in rooms], dtype=float)
    )
    solution = milp(
        c=objective,
        integrality=np.ones(count),
        bounds=bounds,
        constraints=LinearConstraint(
            matrix, np.array([request.guests, 0]), np.array([inf, request.max_rooms])
        ),
        options={"time_limit": 3.0},
    )
    if solution.status == 2:
        return RoomAllocationResponse(
            feasible=False,
            allocations=[],
            total_rooms=0,
            total_capacity=0,
            total_cost_minor=0,
            reasons=["Available inventory cannot fit the requested guests within the room limit"],
        )
    if not solution.success or solution.x is None:
        raise OptimizationSolverError("Room allocation solver did not reach a valid solution")
    allocations = []
    for item, amount in zip(rooms, solution.x, strict=True):
        quantity = int(round(amount))
        if quantity:
            allocations.append(
                RoomAllocationLine(
                    room_type=item.room_type,
                    rooms=quantity,
                    capacity=quantity * item.capacity_per_room,
                    cost_minor=quantity * item.unit_price_minor,
                )
            )
    total_rooms = sum(item.rooms for item in allocations)
    total_capacity = sum(item.capacity for item in allocations)
    total_cost = sum(item.cost_minor for item in allocations)
    if total_rooms > request.max_rooms or total_capacity < request.guests:
        raise OptimizationSolverError("Solver response failed independent feasibility checks")
    return RoomAllocationResponse(
        feasible=True,
        allocations=allocations,
        total_rooms=total_rooms,
        total_capacity=total_capacity,
        total_cost_minor=total_cost,
        reasons=[
            "Minimizes listed room cost while meeting guest capacity and inventory constraints"
        ],
    )


def optimize_revenue(request: RevenueOptimizationRequest) -> RevenueOptimizationResponse:
    products = sorted(request.products, key=lambda item: item.room_type.casefold())
    tiers: list[tuple[int, int, RevenuePriceOption]] = []
    for product_index, product in enumerate(products):
        for option in sorted(product.price_options, key=lambda item: item.price_minor):
            tiers.append((product_index, product.capacity, option))
    tier_count = len(tiers)
    variable_count = tier_count * 2
    objective = np.zeros(variable_count)
    upper = np.zeros(variable_count)
    for index, (_, capacity, option) in enumerate(tiers):
        objective[index] = -option.price_minor
        upper[index] = min(capacity, option.demand_units)
        upper[tier_count + index] = 1

    row_count = tier_count * 2 + len(products)
    matrix = lil_matrix((row_count, variable_count), dtype=float)
    row_upper = np.zeros(row_count)
    row = 0
    for index, (_, capacity, option) in enumerate(tiers):
        matrix[row, index] = 1
        matrix[row, tier_count + index] = -capacity
        row += 1
        matrix[row, index] = 1
        matrix[row, tier_count + index] = -option.demand_units
        row += 1
    for product_index in range(len(products)):
        for index, (owner, _, _) in enumerate(tiers):
            if owner == product_index:
                matrix[row, tier_count + index] = 1
        row_upper[row] = 1
        row += 1
    solution = milp(
        c=objective,
        integrality=np.ones(variable_count),
        bounds=Bounds(np.zeros(variable_count), upper),
        constraints=LinearConstraint(matrix.tocsr(), np.full(row_count, -inf), row_upper),
        options={"time_limit": 3.0},
    )
    if not solution.success or solution.x is None:
        raise OptimizationSolverError(
            "Revenue optimization solver did not reach an optimal solution"
        )

    results: list[RevenueProductResult] = []
    total_revenue = 0
    for product_index, product in enumerate(products):
        selected = [
            (option.price_minor, int(round(solution.x[index])))
            for index, (owner, _, option) in enumerate(tiers)
            if owner == product_index and solution.x[tier_count + index] > 0.5
        ]
        if selected:
            price, units = selected[0]
        else:
            price, units = None, 0
        revenue = (price or 0) * units
        total_revenue += revenue
        results.append(
            RevenueProductResult(
                room_type=product.room_type,
                selected_price_minor=price,
                units_sold=units,
                revenue_minor=revenue,
            )
        )
    if any(
        item.units_sold > product.capacity for item, product in zip(results, products, strict=True)
    ):
        raise OptimizationSolverError("Solver response exceeded product inventory")
    return RevenueOptimizationResponse(
        products=results,
        total_revenue_minor=total_revenue,
        reasons=[
            "Selects at most one discrete price per room type",
            "Integer sales are bounded by inventory and supplied demand at each price",
            "Forecast demand inputs are advisory and require Java-side inventory revalidation",
        ],
    )
