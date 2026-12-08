package com.ashutosh.airBnbApp.repository;

import com.ashutosh.airBnbApp.entity.StripeWebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StripeWebhookEventRepository extends JpaRepository<StripeWebhookEvent, String> {
}
