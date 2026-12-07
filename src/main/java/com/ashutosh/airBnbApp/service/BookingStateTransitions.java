package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.Booking;
import com.ashutosh.airBnbApp.entity.enums.BookingStatus;
import com.ashutosh.airBnbApp.exception.ResourceNotFoundException;
import com.ashutosh.airBnbApp.repository.BookingRepository;
import com.ashutosh.airBnbApp.repository.InventoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.ashutosh.airBnbApp.util.AppUtils.getCurrentUser;

@Service
@RequiredArgsConstructor
public class BookingStateTransitions {
    private final BookingRepository bookings;
    private final InventoryRepository inventory;

    @Transactional
    public String beginRefund(Long id) {
        Booking booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (!getCurrentUser().equals(booking.getUser())) {
            throw new AccessDeniedException("Booking is not owned by the current user");
        }
        if (booking.getBookingStatus() == BookingStatus.REFUND_PENDING) {
            return booking.getPaymentSessionId();
        }
        if (booking.getBookingStatus() != BookingStatus.CONFIRMED) {
            throw new IllegalStateException("Only confirmed bookings can be cancelled");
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
        return booking.getPaymentSessionId();
    }

    @Transactional
    public void completeRefund(Long id, String refundId) {
        Booking booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getBookingStatus() == BookingStatus.REFUNDED) return;
        if (booking.getBookingStatus() != BookingStatus.REFUND_PENDING) {
            throw new IllegalStateException("Refund state changed while provider request was running");
        }
        booking.setRefundId(refundId);
        booking.setBookingStatus(BookingStatus.REFUNDED);
        bookings.save(booking);
    }
}
