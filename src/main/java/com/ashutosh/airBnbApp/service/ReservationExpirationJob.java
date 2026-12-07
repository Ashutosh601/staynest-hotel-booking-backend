package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.entity.Booking;
import com.ashutosh.airBnbApp.entity.enums.BookingStatus;
import com.ashutosh.airBnbApp.repository.BookingRepository;
import com.ashutosh.airBnbApp.repository.InventoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class ReservationExpirationJob {
    private final BookingRepository bookingRepository;
    private final InventoryRepository inventoryRepository;
    private final Clock clock;

    @Value("$" + "{booking.expiration.batch-size:100}")
    private int batchSize;

    @Scheduled(fixedDelayString = "$" + "{booking.expiration.poll-ms:30000}")
    @Transactional
    public void expireDueReservations() {
        List<Booking> due = bookingRepository.lockExpiredReservations(LocalDateTime.now(clock), batchSize);
        for (Booking booking : due) {
            long nights = ChronoUnit.DAYS.between(booking.getCheckInDate(), booking.getCheckOutDate());
            int released = inventoryRepository.releaseReservation(booking.getRoom().getId(),
                    booking.getCheckInDate(), booking.getCheckOutDate(), booking.getRoomsCount());
            if (released != nights) {
                throw new IllegalStateException("Reservation inventory mismatch; expiration batch rolled back");
            }
            booking.setBookingStatus(BookingStatus.EXPIRED);
            bookingRepository.save(booking);
            log.info("Expired reservation bookingId={}", booking.getId());
        }
    }
}
