package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.config.StripeConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StripeConfigTest {
    @Test
    void defaultsToTestModeAndAllowsOnlyTestCredentials() {
        assertDoesNotThrow(() -> new StripeConfig("sk_test_local", "whsec_test", "test"));
        assertDoesNotThrow(() -> new StripeConfig("", "", "test"));
    }

    @Test
    void rejectsLiveModeAndIncompleteTestCredentials() {
        assertThrows(IllegalStateException.class, () -> new StripeConfig("live_placeholder_not_a_secret", "whsec", "test"));
        assertThrows(IllegalStateException.class, () -> new StripeConfig("sk_test_local", "whsec", "live"));
        assertThrows(IllegalStateException.class, () -> new StripeConfig("", "", "live"));
        assertThrows(IllegalStateException.class, () -> new StripeConfig("sk_test_local", "", "test"));
    }
}
