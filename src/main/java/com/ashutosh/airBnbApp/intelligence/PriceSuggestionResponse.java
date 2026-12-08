package com.ashutosh.airBnbApp.intelligence;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record PriceSuggestionResponse(
        double multiplier,
        @JsonProperty("model_version") String modelVersion,
        @JsonProperty("advisory_only") boolean advisoryOnly,
        List<String> reasons) {
}
