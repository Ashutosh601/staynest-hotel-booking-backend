package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.entity.PaymentReconciliation;
import com.ashutosh.airBnbApp.repository.PaymentReconciliationRepository;
import com.ashutosh.airBnbApp.service.PaymentReconciliationService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentReconciliationServiceTest {
    private final PaymentReconciliationRepository tasks = mock(PaymentReconciliationRepository.class);
    private final PaymentReconciliationService service = new PaymentReconciliationService(tasks);

    @Test
    void dueTasksAreLeasedAndAttemptsAreIncrementedBeforeProviderWork() {
        PaymentReconciliation task = task(2);
        when(tasks.lockDue(any(), eq(10))).thenReturn(List.of(task));
        var claims = service.claimDue(10);
        assertEquals(1, claims.size());
        assertEquals("PROCESSING", task.getStatus());
        assertEquals(3, task.getAttemptCount());
        assertTrue(task.getLeaseUntil().isAfter(Instant.now()));
        verify(tasks).save(task);
    }

    @Test
    void transientFailurePersistsExponentialRetryAndOnlySafeErrorClass() {
        PaymentReconciliation task = task(3);
        task.setStatus("PROCESSING");
        when(tasks.findByIdForUpdate(7L)).thenReturn(Optional.of(task));
        var claim = new PaymentReconciliationService.Claim(7L, 19L, "cs_test_19", "stable-key", 3);

        service.retry(claim, new IllegalStateException("provider said token=not-to-persist"));

        assertEquals("PENDING", task.getStatus());
        assertEquals("IllegalStateException", task.getLastError());
        assertNull(task.getLeaseUntil());
        assertTrue(task.getNextAttemptAt().isAfter(Instant.now().plusSeconds(15)));
        assertTrue(task.getNextAttemptAt().isBefore(Instant.now().plusSeconds(30)));
        verify(tasks).save(task);
    }

    @Test
    void exhaustedRetryBudgetMovesRefundToManualReview() {
        PaymentReconciliation task = task(20);
        task.setStatus("PROCESSING");
        when(tasks.findByIdForUpdate(7L)).thenReturn(Optional.of(task));
        service.retry(new PaymentReconciliationService.Claim(7L, 19L, "cs", "key", 20),
                new RuntimeException("provider unavailable"));
        assertEquals("REVIEW", task.getStatus());
        assertNull(task.getLeaseUntil());
    }

    private static PaymentReconciliation task(int attempts) {
        PaymentReconciliation task = new PaymentReconciliation();
        task.setId(7L);
        task.setBookingId(19L);
        task.setPaymentSessionId("cs_test_19");
        task.setIdempotencyKey("stable-key");
        task.setAttemptCount(attempts);
        task.setStatus("PENDING");
        task.setNextAttemptAt(Instant.now());
        return task;
    }
}
