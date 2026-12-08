package com.ashutosh.airBnbApp.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PaymentWorkflowService {
    private final BookingStateTransitions transitions;

    /** Cancellation commits inventory release and a durable refund task before any Stripe call. */
    public void cancelAndRefund(Long bookingId) {
        transitions.beginRefund(bookingId);
    }
}
