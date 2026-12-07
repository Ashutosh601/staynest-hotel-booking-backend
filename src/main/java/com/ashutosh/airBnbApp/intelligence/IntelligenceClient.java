package com.ashutosh.airBnbApp.intelligence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Service
public class IntelligenceClient {
    private final boolean enabled;
    private final RestClient restClient;

    public IntelligenceClient(
            RestClient.Builder builder,
            @Value("${staynest.intelligence.enabled:false}") boolean enabled,
            @Value("${staynest.intelligence.base-url:http://localhost:8090}") String baseUrl,
            @Value("${staynest.intelligence.service-token:}") String serviceToken,
            @Value("${staynest.intelligence.connect-timeout:2s}") Duration connectTimeout,
            @Value("${staynest.intelligence.read-timeout:3s}") Duration readTimeout) {
        this.enabled = enabled;
        if (enabled && (serviceToken == null || serviceToken.isBlank())) {
            throw new IllegalStateException("INTELLIGENCE_SERVICE_TOKEN is required when intelligence integration is enabled");
        }
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        this.restClient = builder.baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("X-Service-Token", serviceToken == null ? "" : serviceToken)
                .build();
    }

    public PriceSuggestionResponse suggestPrice(PriceSuggestionRequest request) {
        if (!enabled) {
            throw new IntelligenceUnavailableException("Advisory pricing is disabled");
        }
        PriceSuggestionResponse response = restClient.post()
                .uri("/api/v1/prices/suggest")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(PriceSuggestionResponse.class);
        if (response == null || !response.advisoryOnly()
                || response.multiplier() < 0.8 || response.multiplier() > 1.5) {
            throw new IntelligenceUnavailableException("Advisory service returned an invalid response");
        }
        return response;
    }
}
