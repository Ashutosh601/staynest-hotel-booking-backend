package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.OutboxEvent;
import com.ashutosh.airBnbApp.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OutboxClaimService {
    private final OutboxEventRepository events;

    @Transactional
    public List<UUID> claim(int batchSize) {
        Instant now = Instant.now();
        List<OutboxEvent> due = events.lockDue(now, batchSize);
        for (OutboxEvent event : due) {
            event.setLeaseUntil(now.plus(Duration.ofMinutes(2)));
            event.setAttempts(event.getAttempts() + 1);
        }
        return due.stream().map(OutboxEvent::getEventId).toList();
    }
}
