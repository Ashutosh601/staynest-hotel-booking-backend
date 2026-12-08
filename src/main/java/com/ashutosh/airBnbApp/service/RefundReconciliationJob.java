package com.ashutosh.airBnbApp.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "payment.reconciliation.enabled", havingValue = "true", matchIfMissing = true)
public class RefundReconciliationJob {
    private final PaymentReconciliationService reconciliation;
    private final RefundProvider provider;
    private final BookingStateTransitions transitions;

    @Value("${payment.reconciliation.batch-size:25}")
    private int batchSize;

    @Scheduled(fixedDelayString = "${payment.reconciliation.poll-ms:15000}")
    public void reconcileDueRefunds() {
        for (PaymentReconciliationService.Claim claim : reconciliation.claimDue(batchSize)) {
            try {
                String refundId = provider.refundCheckout(claim.paymentSessionId(), claim.idempotencyKey());
                transitions.completeRefund(claim.bookingId(), claim.id(), refundId);
            } catch (PermanentRefundFailure failure) {
                reconciliation.sendToManualReview(claim, failure);
                log.error("Refund requires manual review bookingId={} reason={}", claim.bookingId(), failure.getMessage());
            } catch (Exception failure) {
                reconciliation.retry(claim, failure);
                log.warn("Refund reconciliation deferred bookingId={} failure={}",
                        claim.bookingId(), failure.getClass().getSimpleName());
            }
        }
    }
}
