package com.ashutosh.airBnbApp.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "stripe_webhook_event")
@Getter
@Setter
@NoArgsConstructor
public class StripeWebhookEvent {
    @Id
    @Column(name = "event_id", length = 255)
    private String eventId;

    @Column(nullable = false, length = 120)
    private String eventType;

    @Column(nullable = false)
    private Instant processedAt;

    public StripeWebhookEvent(String eventId, String eventType, Instant processedAt) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.processedAt = processedAt;
    }
}
