package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.PaymentReconciliation;
import com.ashutosh.airBnbApp.repository.PaymentReconciliationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PaymentReconciliationService {
    private static final int MAX_ATTEMPTS_BEFORE_REVIEW = 20;
    private final PaymentReconciliationRepository tasks;

    @Transactional
    public List<Claim> claimDue(int batchSize) {
        Instant now = Instant.now();
        List<PaymentReconciliation> due = tasks.lockDue(now, batchSize);
        for (PaymentReconciliation task : due) {
            task.setStatus("PROCESSING");
            task.setAttemptCount(task.getAttemptCount() + 1);
            task.setLeaseUntil(now.plus(Duration.ofMinutes(2)));
            tasks.save(task);
        }
        return due.stream().map(task -> new Claim(task.getId(), task.getBookingId(),
                task.getPaymentSessionId(), task.getIdempotencyKey(), task.getAttemptCount())).toList();
    }

    @Transactional
    public void retry(Claim claim, Exception failure) {
        PaymentReconciliation task = locked(claim.id());
        if (!"PROCESSING".equals(task.getStatus())) return;
        if (task.getAttemptCount() >= MAX_ATTEMPTS_BEFORE_REVIEW) {
            task.setStatus("REVIEW");
            task.setLeaseUntil(null);
            task.setLastError(safeError(failure));
            tasks.save(task);
            return;
        }
        long delay = Math.min(21_600L, 5L << Math.min(task.getAttemptCount() - 1, 12));
        task.setStatus("PENDING");
        task.setNextAttemptAt(Instant.now().plusSeconds(delay));
        task.setLeaseUntil(null);
        task.setLastError(safeError(failure));
        tasks.save(task);
    }

    @Transactional
    public void sendToManualReview(Claim claim, PermanentRefundFailure failure) {
        PaymentReconciliation task = locked(claim.id());
        task.setStatus("REVIEW");
        task.setLeaseUntil(null);
        task.setLastError(safeError(failure));
        tasks.save(task);
    }

    private PaymentReconciliation locked(Long id) {
        return tasks.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalStateException("Refund reconciliation task disappeared"));
    }

    private String safeError(Exception exception) {
        String value = exception.getClass().getSimpleName();
        return value.length() > 1000 ? value.substring(0, 1000) : value;
    }

    public record Claim(Long id, Long bookingId, String paymentSessionId, String idempotencyKey, int attempt) { }
}
