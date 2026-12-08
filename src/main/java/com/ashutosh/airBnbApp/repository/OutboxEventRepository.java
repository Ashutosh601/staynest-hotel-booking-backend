package com.ashutosh.airBnbApp.repository;

import com.ashutosh.airBnbApp.entity.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {
    @Query(value = "SELECT * FROM outbox_event WHERE published_at IS NULL AND available_at <= :now AND (lease_until IS NULL OR lease_until <= :now) ORDER BY available_at, event_id LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<OutboxEvent> lockDue(@Param("now") Instant now, @Param("batchSize") int batchSize);
}
