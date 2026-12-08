package com.ashutosh.airBnbApp.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "staynest.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayJob {
    private final OutboxClaimService claims;
    private final OutboxDeliveryService delivery;

    @Scheduled(fixedDelayString = "${staynest.outbox.poll-ms:5000}")
    public void relayDueEvents() {
        if (!delivery.isEnabled()) return;
        for (UUID id : claims.claim(100)) {
            try {
                delivery.deliver(id);
            } catch (RuntimeException exception) {
                log.warn("Outbox delivery deferred eventId={} error={}", id, exception.getClass().getSimpleName());
            }
        }
    }
}
