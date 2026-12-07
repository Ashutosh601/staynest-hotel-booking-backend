package com.ashutosh.airBnbApp.service;

import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentWorkflowService {
    private final BookingStateTransitions transitions;

    public void cancelAndRefund(Long bookingId) {
        String sessionId = transitions.beginRefund(bookingId);
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalStateException("Payment reference is missing; refund needs manual review");
        }
        try {
            Session session = Session.retrieve(sessionId);
            if (session.getPaymentIntent() == null) {
                throw new IllegalStateException("Payment intent is unavailable; refund needs manual review");
            }
            Refund refund = Refund.create(
                    RefundCreateParams.builder().setPaymentIntent(session.getPaymentIntent()).build(),
                    RequestOptions.builder().setIdempotencyKey("staynest-refund-" + bookingId).build());
            transitions.completeRefund(bookingId, refund.getId());
        } catch (StripeException exception) {
            log.warn("Provider refund needs retry bookingId={}", bookingId);
            throw new IllegalStateException("Refund is pending provider reconciliation", exception);
        }
    }
}
