package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.config.StripeConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StripeConfigTest {
    @Test
    void defaultsToTestModeAndAllowsExplicitLiveModeWithMatchingCredentials() {
        assertDoesNotThrow(() -> new StripeConfig("sk_test_local", "whsec_test", "test"));
        assertDoesNotThrow(() -> new StripeConfig("sk_live_local", "whsec_live", "live"));
    }

    @Test
    void rejectsMismatchedOrIncompleteLiveCredentials() {
        assertThrows(IllegalStateException.class, () -> new StripeConfig("sk_live_local", "whsec", "test"));
        assertThrows(IllegalStateException.class, () -> new StripeConfig("sk_test_local", "whsec", "live"));
        assertThrows(IllegalStateException.class, () -> new StripeConfig("", "", "live"));
        assertThrows(IllegalStateException.class, () -> new StripeConfig("sk_test_local", "", "test"));
    }
}
