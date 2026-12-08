package com.ashutosh.airBnbApp.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "booking.expiration.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class ReservationExpirationScheduler {
    private final ReservationExpirationJob job;

    @Scheduled(fixedDelayString = "${booking.expiration.poll-ms:30000}")
    public void runExpirationBatch() {
        job.expireDueReservations();
    }
}
