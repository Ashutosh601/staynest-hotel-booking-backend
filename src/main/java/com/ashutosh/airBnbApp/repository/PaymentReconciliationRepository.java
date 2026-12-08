package com.ashutosh.airBnbApp.repository;

import com.ashutosh.airBnbApp.entity.PaymentReconciliation;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentReconciliationRepository extends JpaRepository<PaymentReconciliation, Long> {
    Optional<PaymentReconciliation> findByBookingId(Long bookingId);

    @Query(value = "SELECT * FROM payment_reconciliation WHERE (status = 'PENDING' AND next_attempt_at <= :now) OR (status = 'PROCESSING' AND lease_until <= :now) ORDER BY next_attempt_at, id LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<PaymentReconciliation> lockDue(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PaymentReconciliation r where r.id = :id")
    Optional<PaymentReconciliation> findByIdForUpdate(@Param("id") Long id);
}
