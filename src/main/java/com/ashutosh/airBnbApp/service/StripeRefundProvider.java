package com.ashutosh.airBnbApp.service;

import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import org.springframework.stereotype.Component;

@Component
public class StripeRefundProvider implements RefundProvider {
    @Override
    public String refundCheckout(String checkoutSessionId, String idempotencyKey) throws Exception {
        if (com.stripe.Stripe.apiKey == null || com.stripe.Stripe.apiKey.isBlank()) {
            throw new IllegalStateException("Stripe test credentials are not configured");
        }
        Session session = Session.retrieve(checkoutSessionId);
        String paymentIntent = session.getPaymentIntent();
        if (paymentIntent == null || paymentIntent.isBlank()) {
            throw new PermanentRefundFailure("Checkout session has no payment intent");
        }
        try {
            Refund refund = Refund.create(
                    RefundCreateParams.builder().setPaymentIntent(paymentIntent).build(),
                    RequestOptions.builder().setIdempotencyKey(idempotencyKey).build());
            return refund.getId();
        } catch (StripeException exception) {
            throw exception;
        }
    }
}
