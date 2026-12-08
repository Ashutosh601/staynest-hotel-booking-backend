package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.entity.Booking;
import com.ashutosh.airBnbApp.entity.User;
import com.ashutosh.airBnbApp.entity.enums.BookingStatus;
import com.ashutosh.airBnbApp.repository.BookingRepository;
import com.ashutosh.airBnbApp.repository.InventoryRepository;
import com.ashutosh.airBnbApp.repository.PaymentReconciliationRepository;
import com.ashutosh.airBnbApp.service.BookingStateTransitions;
import com.ashutosh.airBnbApp.service.OutboxService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class BookingStateTransitionsTest {
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final InventoryRepository inventory = mock(InventoryRepository.class);
    private final PaymentReconciliationRepository reconciliations = mock(PaymentReconciliationRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final java.time.Clock clock = java.time.Clock.systemUTC();
    private final BookingStateTransitions transitions = new BookingStateTransitions(bookings, inventory, reconciliations, outbox, clock);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void retriesRefundFromPendingStateWithoutReleasingInventoryAgain() {
        User owner = new User();
        owner.setId(5L);
        owner.setRoles(java.util.Set.of());
        authenticate(owner);
        Booking booking = new Booking();
        booking.setId(19L);
        booking.setUser(owner);
        booking.setBookingStatus(BookingStatus.REFUND_PENDING);
        booking.setPaymentSessionId("cs_test_retry");
        when(bookings.findByIdForUpdate(19L)).thenReturn(Optional.of(booking));

        assertEquals("cs_test_retry", transitions.beginRefund(19L));
        verify(inventory, never()).cancelBooking(anyLong(), any(), any(), anyInt());
    }

    @Test
    void applyingTheSameRefundResultTwiceIsIdempotent() {
        Booking booking = new Booking();
        booking.setId(19L);
        booking.setBookingStatus(BookingStatus.REFUNDED);
        when(bookings.findByIdForUpdate(19L)).thenReturn(Optional.of(booking));

        transitions.completeRefund(19L, 1L, "re_test_already_completed");
        verify(bookings, never()).save(any());
        assertEquals(BookingStatus.REFUNDED, booking.getBookingStatus());
    }

    @Test
    void paymentInitializationIsOwnerCheckedAndIdempotent() {
        User owner = new User();
        owner.setId(5L);
        owner.setRoles(java.util.Set.of());
        authenticate(owner);
        Booking booking = new Booking();
        booking.setId(23L);
        booking.setUser(owner);
        booking.setExpiresAt(LocalDateTime.now(java.time.Clock.systemUTC()).plusMinutes(5));
        booking.setBookingStatus(BookingStatus.GUESTS_ADDED);
        when(bookings.findByIdForUpdate(23L)).thenReturn(Optional.of(booking));

        transitions.beginPayment(23L);
        transitions.beginPayment(23L);

        assertEquals(BookingStatus.PAYMENTS_PENDING, booking.getBookingStatus());
        verify(bookings, times(1)).save(booking);
        verify(outbox, times(1)).record(anyString(), eq(23L), eq("BOOKING_PAYMENT_REQUESTED"), any());
    }

    @Test
    void cancellationWithoutPaymentReferenceDoesNotReleaseInventory() {
        User owner = new User();
        owner.setId(5L);
        owner.setRoles(java.util.Set.of());
        authenticate(owner);
        Booking booking = new Booking();
        booking.setId(24L);
        booking.setUser(owner);
        booking.setBookingStatus(BookingStatus.CONFIRMED);
        when(bookings.findByIdForUpdate(24L)).thenReturn(Optional.of(booking));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> transitions.beginRefund(24L));
        verify(inventory, never()).findAndLockAnyInventory(anyLong(), any(), any());
        verify(inventory, never()).cancelBooking(anyLong(), any(), any(), anyInt());
        verify(bookings, never()).save(any());
    }

    @Test
    void failedPaymentReleasesEveryReservedNightAndIsIdempotent() {
        Booking booking = new Booking();
        booking.setId(31L);
        booking.setBookingStatus(BookingStatus.PAYMENTS_PENDING);
        booking.setCheckInDate(java.time.LocalDate.parse("2026-12-20"));
        booking.setCheckOutDate(java.time.LocalDate.parse("2026-12-22"));
        booking.setRoomsCount(1);
        booking.setRoom(new com.ashutosh.airBnbApp.entity.Room());
        booking.getRoom().setId(42L);
        when(bookings.findByIdForUpdate(31L)).thenReturn(Optional.of(booking));
        when(inventory.releaseReservation(42L, booking.getCheckInDate(), booking.getCheckOutDate(), 1))
                .thenReturn(2);

        transitions.failPendingPayment(31L, "checkout.session.async_payment_failed");
        transitions.failPendingPayment(31L, "checkout.session.expired");

        assertEquals(BookingStatus.PAYMENT_FAILED, booking.getBookingStatus());
        verify(inventory, times(1)).releaseReservation(42L,
                booking.getCheckInDate(), booking.getCheckOutDate(), 1);
        verify(outbox, times(1)).record(eq("booking"), eq(31L), eq("BOOKING_PAYMENT_FAILED"), any());
    }

    @Test
    void lateSuccessfulPaymentQueuesRefundWithoutReconfirmingReleasedInventory() {
        Booking booking = new Booking();
        booking.setId(32L);
        booking.setBookingStatus(BookingStatus.EXPIRED);
        booking.setPaymentSessionId("cs_late_success");
        when(bookings.findWithPaymentDataByIdForUpdate(32L)).thenReturn(Optional.of(booking));
        when(reconciliations.findByBookingId(32L)).thenReturn(Optional.empty());

        transitions.completePayment(32L);

        assertEquals(BookingStatus.REFUND_PENDING, booking.getBookingStatus());
        verify(reconciliations).save(argThat(task -> task.getBookingId().equals(32L)
                && task.getPaymentSessionId().equals("cs_late_success")
                && task.getIdempotencyKey().equals("staynest-refund-32")));
        verify(inventory, never()).confirmBooking(anyLong(), any(), any(), anyInt());
        verify(outbox).record(eq("booking"), eq(32L), eq("BOOKING_LATE_PAYMENT_REFUND_REQUESTED"), any());
    }

    private static void authenticate(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, "test", user.getAuthorities()));
    }
}
