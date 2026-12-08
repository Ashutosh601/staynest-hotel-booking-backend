package com.ashutosh.airBnbApp.intelligence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClient;
import org.slf4j.MDC;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.function.LongSupplier;

@Service
public class IntelligenceClient {
    private final boolean enabled;
    private final RestClient restClient;
    private final int maxAttempts;
    private final int failureThreshold;
    private final long circuitOpenNanos;
    private final LongSupplier ticker;
    private final Counter fallbackCounter;
    private int consecutiveFailures;
    private long openUntilNanos;
    private boolean halfOpenProbeInFlight;

    @Autowired
    public IntelligenceClient(
            RestClient.Builder builder,
            @Value("${staynest.intelligence.enabled:false}") boolean enabled,
            @Value("${staynest.intelligence.base-url:http://localhost:8090}") String baseUrl,
            @Value("${staynest.intelligence.service-token:}") String serviceToken,
            @Value("${staynest.intelligence.connect-timeout:2s}") Duration connectTimeout,
            @Value("${staynest.intelligence.read-timeout:3s}") Duration readTimeout,
            @Value("${staynest.intelligence.retry.max-attempts:2}") int maxAttempts,
            @Value("${staynest.intelligence.circuit.failure-threshold:3}") int failureThreshold,
            @Value("${staynest.intelligence.circuit.open-duration:10s}") Duration circuitOpenDuration,
            MeterRegistry meterRegistry) {
        this(builder, enabled, baseUrl, serviceToken, connectTimeout, readTimeout, maxAttempts,
                failureThreshold, circuitOpenDuration, System::nanoTime, meterRegistry);
    }

    public IntelligenceClient(RestClient.Builder builder, boolean enabled, String baseUrl,
                              String serviceToken, Duration connectTimeout, Duration readTimeout) {
        this(builder, enabled, baseUrl, serviceToken, connectTimeout, readTimeout,
                2, 3, Duration.ofSeconds(10), System::nanoTime, new SimpleMeterRegistry());
    }

    public IntelligenceClient(RestClient.Builder builder, boolean enabled, String baseUrl,
                              String serviceToken, Duration connectTimeout, Duration readTimeout,
                              int maxAttempts, int failureThreshold, Duration circuitOpenDuration,
                              LongSupplier ticker) {
        this(builder, enabled, baseUrl, serviceToken, connectTimeout, readTimeout, maxAttempts,
                failureThreshold, circuitOpenDuration, ticker, new SimpleMeterRegistry());
    }

    public IntelligenceClient(RestClient.Builder builder, boolean enabled, String baseUrl,
                              String serviceToken, Duration connectTimeout, Duration readTimeout,
                              int maxAttempts, int failureThreshold, Duration circuitOpenDuration,
                              LongSupplier ticker, MeterRegistry meterRegistry) {
        this.enabled = enabled;
        if (enabled && (serviceToken == null || serviceToken.isBlank())) {
            throw new IllegalStateException("INTELLIGENCE_SERVICE_TOKEN is required when intelligence integration is enabled");
        }
        if (maxAttempts < 1 || failureThreshold < 1 || circuitOpenDuration.isNegative()
                || circuitOpenDuration.isZero()) {
            throw new IllegalArgumentException("Invalid intelligence retry or circuit-breaker configuration");
        }
        this.maxAttempts = maxAttempts;
        this.failureThreshold = failureThreshold;
        this.circuitOpenNanos = circuitOpenDuration.toNanos();
        this.ticker = ticker;
        this.fallbackCounter = Counter.builder("staynest.intelligence.fallbacks")
                .description("Advisory responses served using the neutral Java fallback")
                .register(meterRegistry);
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
        if (!allowCall()) return fallback();

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                var requestSpec = restClient.post()
                        .uri("/api/v1/prices/suggest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request);
                String correlationId = MDC.get("correlationId");
                if (correlationId != null && !correlationId.isBlank()) {
                    requestSpec.header("X-Correlation-ID", correlationId);
                }
                PriceSuggestionResponse response = requestSpec.retrieve()
                        .body(PriceSuggestionResponse.class);
                if (response == null || !response.advisoryOnly()
                        || !Double.isFinite(response.multiplier())
                        || response.multiplier() < 0.8 || response.multiplier() > 1.5
                        || response.modelVersion() == null || response.modelVersion().isBlank()) {
                    throw new IntelligenceUnavailableException("Advisory service returned an invalid response");
                }
                recordSuccess();
                return response;
            } catch (RestClientException | IntelligenceUnavailableException exception) {
                if (attempt == maxAttempts || !isRetryable(exception)) break;
            }
        }
        recordFailure();
        return fallback();
    }

    private boolean isRetryable(RuntimeException failure) {
        if (failure instanceof HttpStatusCodeException statusFailure) {
            return statusFailure.getStatusCode().is5xxServerError()
                    || statusFailure.getStatusCode().value() == 429;
        }
        return true;
    }

    private synchronized boolean allowCall() {
        if (openUntilNanos == 0) return true;
        if (ticker.getAsLong() < openUntilNanos || halfOpenProbeInFlight) return false;
        halfOpenProbeInFlight = true;
        return true;
    }

    private synchronized void recordSuccess() {
        consecutiveFailures = 0;
        openUntilNanos = 0;
        halfOpenProbeInFlight = false;
    }

    private synchronized void recordFailure() {
        consecutiveFailures++;
        if (halfOpenProbeInFlight || consecutiveFailures >= failureThreshold) {
            openUntilNanos = ticker.getAsLong() + circuitOpenNanos;
        }
        halfOpenProbeInFlight = false;
    }

    private PriceSuggestionResponse fallback() {
        fallbackCounter.increment();
        return new PriceSuggestionResponse(1.0, "java-neutral-fallback", true,
                List.of("Advisory service unavailable; neutral multiplier applied"));
    }
}
