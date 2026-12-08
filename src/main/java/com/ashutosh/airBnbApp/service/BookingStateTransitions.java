package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.Booking;
import com.ashutosh.airBnbApp.entity.PaymentReconciliation;
import com.ashutosh.airBnbApp.entity.enums.BookingStatus;
import com.ashutosh.airBnbApp.exception.ResourceNotFoundException;
import com.ashutosh.airBnbApp.repository.BookingRepository;
import com.ashutosh.airBnbApp.repository.InventoryRepository;
import com.ashutosh.airBnbApp.repository.PaymentReconciliationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.LocalDateTime;
import static com.ashutosh.airBnbApp.util.AppUtils.getCurrentUser;

@Service
@RequiredArgsConstructor
public class BookingStateTransitions {
    private final BookingRepository bookings;
    private final InventoryRepository inventory;
    private final PaymentReconciliationRepository reconciliations;
    private final OutboxService outbox;
    private final Clock clock;

    @Transactional
    public void beginPayment(Long id) {
        Booking booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (!getCurrentUser().equals(booking.getUser())) {
            throw new AccessDeniedException("Booking is not owned by the current user");
        }
        if (booking.getExpiresAt() != null && booking.getExpiresAt().isBefore(LocalDateTime.now(clock))) {
            throw new IllegalStateException("Booking has already expired");
        }
        if (booking.getBookingStatus() == BookingStatus.PAYMENTS_PENDING) return;
        if (booking.getBookingStatus() != BookingStatus.GUESTS_ADDED) {
            throw new IllegalStateException("Guests must be added before payment can be initiated");
        }
        booking.setBookingStatus(BookingStatus.PAYMENTS_PENDING);
        bookings.save(booking);
        outbox.record("booking", booking.getId(), "BOOKING_PAYMENT_REQUESTED",
                java.util.Map.of("booking_id", booking.getId(), "status", "PAYMENTS_PENDING"));
    }

    @Transactional
    public String beginRefund(Long id) {
        Booking booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (!getCurrentUser().equals(booking.getUser())) {
            throw new AccessDeniedException("Booking is not owned by the current user");
        }
        if (booking.getBookingStatus() == BookingStatus.REFUND_PENDING) {
            if (reconciliations.findByBookingId(id).isEmpty() && booking.getPaymentSessionId() != null) {
                enqueueRefund(booking);
            }
            return booking.getPaymentSessionId();
        }
        if (booking.getBookingStatus() != BookingStatus.CONFIRMED) {
            throw new IllegalStateException("Only confirmed bookings can be cancelled");
        }
        if (booking.getPaymentSessionId() == null || booking.getPaymentSessionId().isBlank()) {
            throw new IllegalStateException("Payment reference is missing; cancellation requires manual review");
        }
        long nights = java.time.temporal.ChronoUnit.DAYS.between(
                booking.getCheckInDate(), booking.getCheckOutDate());
        int locked = inventory.findAndLockAnyInventory(booking.getRoom().getId(),
                booking.getCheckInDate(), booking.getCheckOutDate()).size();
        if (locked != nights) throw new IllegalStateException("Confirmed inventory needs review");
        int released = inventory.cancelBooking(booking.getRoom().getId(),
                booking.getCheckInDate(), booking.getCheckOutDate(), booking.getRoomsCount());
        if (released != nights) throw new IllegalStateException("Cancellation could not restore all inventory");
        booking.setBookingStatus(BookingStatus.REFUND_PENDING);
        bookings.save(booking);
        enqueueRefund(booking);
        outbox.record("booking", booking.getId(), "BOOKING_REFUND_REQUESTED",
                java.util.Map.of("booking_id", booking.getId(), "status", "REFUND_PENDING"));
        return booking.getPaymentSessionId();
    }

    private void enqueueRefund(Booking booking) {
        PaymentReconciliation task = new PaymentReconciliation();
        task.setBookingId(booking.getId());
        task.setPaymentSessionId(booking.getPaymentSessionId());
        task.setIdempotencyKey("staynest-refund-" + booking.getId());
        reconciliations.save(task);
    }

    @Transactional
    public void completePayment(Long id) {
        Booking booking = bookings.findWithPaymentDataByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getBookingStatus() == BookingStatus.CONFIRMED
                || (booking.getBookingStatus() == BookingStatus.REFUND_PENDING
                && reconciliations.findByBookingId(id).isPresent())) return;
        if (booking.getBookingStatus() == BookingStatus.PAYMENTS_PENDING) {
            long nights = java.time.temporal.ChronoUnit.DAYS.between(
                    booking.getCheckInDate(), booking.getCheckOutDate());
            int locked = inventory.findAndLockReservedInventory(booking.getRoom().getId(),
                    booking.getCheckInDate(), booking.getCheckOutDate(), booking.getRoomsCount()).size();
            if (locked != nights) throw new IllegalStateException("Reserved inventory is inconsistent; manual review required");
            int confirmed = inventory.confirmBooking(booking.getRoom().getId(),
                    booking.getCheckInDate(), booking.getCheckOutDate(), booking.getRoomsCount());
            if (confirmed != nights) throw new IllegalStateException("Inventory changed while confirming payment");
            booking.setBookingStatus(BookingStatus.CONFIRMED);
            bookings.save(booking);
            outbox.record("booking", id, "BOOKING_CONFIRMED",
                    java.util.Map.of("booking_id", id, "status", "CONFIRMED"));
            return;
        }
        if (booking.getBookingStatus() == BookingStatus.EXPIRED
                || booking.getBookingStatus() == BookingStatus.PAYMENT_FAILED
                || booking.getBookingStatus() == BookingStatus.CANCELLED) {
            if (booking.getPaymentSessionId() == null || booking.getPaymentSessionId().isBlank()) {
                throw new IllegalStateException("Late payment has no provider reference; manual review required");
            }
            booking.setBookingStatus(BookingStatus.REFUND_PENDING);
            bookings.save(booking);
            if (reconciliations.findByBookingId(id).isEmpty()) enqueueRefund(booking);
            outbox.record("booking", id, "BOOKING_LATE_PAYMENT_REFUND_REQUESTED",
                    java.util.Map.of("booking_id", id, "status", "REFUND_PENDING"));
            return;
        }
        throw new IllegalStateException("Payment completion conflicts with booking state");
    }

    @Transactional
    public void failPendingPayment(Long id, String reason) {
        Booking booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getBookingStatus() != BookingStatus.PAYMENTS_PENDING) return;
        long nights = java.time.temporal.ChronoUnit.DAYS.between(
                booking.getCheckInDate(), booking.getCheckOutDate());
        int released = inventory.releaseReservation(booking.getRoom().getId(),
                booking.getCheckInDate(), booking.getCheckOutDate(), booking.getRoomsCount());
        if (released != nights) throw new IllegalStateException("Failed payment inventory is inconsistent");
        booking.setBookingStatus(BookingStatus.PAYMENT_FAILED);
        bookings.save(booking);
        outbox.record("booking", id, "BOOKING_PAYMENT_FAILED",
                java.util.Map.of("booking_id", id, "status", "PAYMENT_FAILED", "reason", reason));
    }

    @Transactional
    public void completeRefund(Long id, Long reconciliationId, String refundId) {
        Booking booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getBookingStatus() == BookingStatus.REFUNDED) {
            PaymentReconciliation task = reconciliations.findByIdForUpdate(reconciliationId).orElse(null);
            if (task != null && !"SUCCEEDED".equals(task.getStatus())) {
                task.setStatus("SUCCEEDED");
                task.setProviderRefundId(booking.getRefundId());
                task.setLeaseUntil(null);
                reconciliations.save(task);
            }
            return;
        }
        if (booking.getBookingStatus() != BookingStatus.REFUND_PENDING) {
            throw new IllegalStateException("Refund state changed while provider request was running");
        }
        booking.setRefundId(refundId);
        booking.setBookingStatus(BookingStatus.REFUNDED);
        bookings.save(booking);
        PaymentReconciliation task = reconciliations.findByIdForUpdate(reconciliationId)
                .orElseThrow(() -> new IllegalStateException("Refund reconciliation task is missing"));
        task.setStatus("SUCCEEDED");
        task.setProviderRefundId(refundId);
        task.setLeaseUntil(null);
        task.setLastError(null);
        reconciliations.save(task);
        outbox.record("booking", id, "BOOKING_REFUNDED",
                java.util.Map.of("booking_id", id, "refund_id", refundId, "status", "REFUNDED"));
    }
}
