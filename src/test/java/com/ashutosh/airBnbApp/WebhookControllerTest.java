package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.controller.WebhookController;
import com.ashutosh.airBnbApp.service.BookingService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class WebhookControllerTest {
    private static final String SECRET = "whsec_" + Base64.getEncoder()
            .encodeToString("staynest-webhook-test-secret".getBytes(StandardCharsets.UTF_8));
    private static final String PAYLOAD = """
            {"id":"evt_test_123","object":"event","api_version":"2025-06-30.basil","created":1765000000,
             "data":{"object":{"id":"cs_test_123","object":"checkout.session","payment_status":"paid"}},
             "livemode":false,"pending_webhooks":1,"type":"checkout.session.completed"}
            """;

    @Test
    void validStripeSignaturePassesVerifiedEventToPaymentWorkflow() throws Exception {
        BookingService bookings = mock(BookingService.class);
        WebhookController controller = controller(bookings);

        var response = controller.capturePayments(PAYLOAD, signature(PAYLOAD));

        assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
        verify(bookings).capturePayment(argThat(event -> "evt_test_123".equals(event.getId())
                && "checkout.session.completed".equals(event.getType())));
    }

    @Test
    void invalidStripeSignatureIsRejectedWithoutCallingPaymentWorkflow() {
        BookingService bookings = mock(BookingService.class);
        WebhookController controller = controller(bookings);

        var response = controller.capturePayments(PAYLOAD, "t=1,v1=invalid");

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(bookings);
    }

    private static WebhookController controller(BookingService bookings) {
        WebhookController controller = new WebhookController(bookings);
        ReflectionTestUtils.setField(controller, "endpointSecret", SECRET);
        return controller;
    }

    private static String signature(String payload) throws Exception {
        long timestamp = java.time.Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        // Stripe's Java SDK treats the configured endpoint secret as the HMAC key verbatim.
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(digest);
    }
}
