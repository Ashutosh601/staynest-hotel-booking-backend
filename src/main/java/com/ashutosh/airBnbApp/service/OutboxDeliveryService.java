package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.OutboxEvent;
import com.ashutosh.airBnbApp.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import jakarta.annotation.PostConstruct;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OutboxDeliveryService {
    private final OutboxEventRepository events;
    private final ObjectMapper mapper;
    private final RestClient.Builder restClientBuilder;
    private RestClient restClient;

    @Value("${staynest.outbox.delivery-url:}")
    private String deliveryUrl;

    @Value("${staynest.outbox.service-token:}")
    private String serviceToken;

    @PostConstruct
    void initializeHttpClient() {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requests.setReadTimeout(Duration.ofSeconds(5));
        restClient = restClientBuilder.requestFactory(requests).build();
    }

    public boolean isEnabled() { return deliveryUrl != null && !deliveryUrl.isBlank(); }

    public void deliver(UUID eventId) {
        OutboxEvent event = events.findById(eventId).orElseThrow();
        if (event.getPublishedAt() != null) return;
        try {
            Map<String, Object> envelope = Map.of(
                    "event_id", event.getEventId(),
                    "aggregate_type", event.getAggregateType(),
                    "aggregate_id", event.getAggregateId(),
                    "event_type", event.getEventType(),
                    "occurred_at", event.getCreatedAt(),
                    "payload", mapper.readTree(event.getPayload()));
            RestClient.RequestBodySpec request = restClient.post()
                    .uri(deliveryUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Event-Id", event.getEventId().toString())
                    .header("Idempotency-Key", event.getEventId().toString());
            if (serviceToken != null && !serviceToken.isBlank()) {
                request.header("X-Service-Token", serviceToken);
            }
            request.body(envelope).retrieve().toBodilessEntity();
            event.setPublishedAt(Instant.now());
            event.setLeaseUntil(null);
            event.setLastError(null);
            events.save(event);
        } catch (Exception exception) {
            long backoffSeconds = Math.min(3600L, 1L << Math.min(event.getAttempts(), 11));
            event.setAvailableAt(Instant.now().plusSeconds(backoffSeconds));
            event.setLeaseUntil(null);
            event.setLastError(exception.getClass().getSimpleName());
            events.save(event);
        }
    }
}
