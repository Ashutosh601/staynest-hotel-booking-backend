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
        if (!mode.equals("test") && !mode.equals("live")) {
            throw new IllegalStateException("STRIPE_MODE must be either test or live");
        }
        String expectedPrefix = mode.equals("live") ? "sk_live_" : "sk_test_";
        if (!stripeSecretKey.isBlank() && !stripeSecretKey.startsWith(expectedPrefix)) {
            throw new IllegalStateException("STRIPE_SECRET_KEY does not match STRIPE_MODE");
        }
        if (mode.equals("live") && stripeSecretKey.isBlank()) {
            throw new IllegalStateException("STRIPE_SECRET_KEY is required in live mode");
        }
        if (!stripeSecretKey.isBlank() && (webhookSecret == null || webhookSecret.isBlank())) {
            throw new IllegalStateException("STRIPE_WEBHOOK_SECRET is required when Stripe is configured");
        }
        Stripe.apiKey = stripeSecretKey;
    }
}
