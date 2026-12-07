package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.dto.BookingRequest;
import com.ashutosh.airBnbApp.service.BookingRules;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookingRulesTest {
    private final BookingRules rules = new BookingRules(
            Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void checkoutDateIsExclusiveAndAdjacentBookingsDoNotOverlap() {
        BookingRequest request = request(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 9), 1);
        assertEquals(2, rules.validateAndCountNights(request));
    }

    @Test
    void rejectsPastOrReversedDatesAndInvalidRoomCounts() {
        assertThrows(IllegalArgumentException.class,
                () -> rules.validateAndCountNights(request(
                        LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 8), 1)));
        assertThrows(IllegalArgumentException.class,
                () -> rules.validateAndCountNights(request(
                        LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8), 1)));
        assertThrows(IllegalArgumentException.class,
                () -> rules.validateAndCountNights(request(
                        LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9), 0)));
    }

    private BookingRequest request(LocalDate start, LocalDate end, int rooms) {
        BookingRequest request = new BookingRequest();
        request.setCheckInDate(start);
        request.setCheckOutDate(end);
        request.setRoomsCount(rooms);
        return request;
    }
}
