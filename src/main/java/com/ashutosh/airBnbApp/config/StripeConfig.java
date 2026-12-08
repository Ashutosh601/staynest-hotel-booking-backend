package com.ashutosh.airBnbApp.config;

import com.stripe.Stripe;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

@Configuration
public class StripeConfig {
    public StripeConfig(
            @Value("${stripe.secret.key:}") String stripeSecretKey,
            @Value("${stripe.webhook.secret:}") String webhookSecret,
            @Value("${stripe.mode:test}") String stripeMode) {
        String mode = stripeMode.toLowerCase(java.util.Locale.ROOT);
        if (!mode.equals("test")) {
            throw new IllegalStateException("Only Stripe test mode is supported");
        }
        if (!stripeSecretKey.isBlank() && !stripeSecretKey.startsWith("sk_test_")) {
            throw new IllegalStateException("STRIPE_SECRET_KEY must be a test-mode key");
        }
        if (!stripeSecretKey.isBlank() && (webhookSecret == null || webhookSecret.isBlank())) {
            throw new IllegalStateException("STRIPE_WEBHOOK_SECRET is required when Stripe is configured");
        }
        Stripe.apiKey = stripeSecretKey;
    }
}
