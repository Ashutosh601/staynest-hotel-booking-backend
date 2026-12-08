package com.ashutosh.airBnbApp.intelligence;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record PriceSuggestionRequest(
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") @JsonProperty("target_date") LocalDate targetDate,
        @Min(0) @Max(730) @JsonProperty("lead_time_days") int leadTimeDays,
        @DecimalMin("0.0") @DecimalMax("1.0") @JsonProperty("occupancy_rate") double occupancyRate) {
}
