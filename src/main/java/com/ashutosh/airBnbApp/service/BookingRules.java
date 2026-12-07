package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.dto.BookingRequest;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

public class BookingRules {
    private final Clock clock;

    public BookingRules(Clock clock) {
        this.clock = clock;
    }

    public long validateAndCountNights(BookingRequest request) {
        if (request == null || request.getCheckInDate() == null || request.getCheckOutDate() == null) {
            throw new IllegalArgumentException("Check-in and checkout dates are required");
        }
        if (request.getCheckInDate().isBefore(java.time.LocalDate.now(clock))
                || !request.getCheckOutDate().isAfter(request.getCheckInDate())) {
            throw new IllegalArgumentException("Check-in must not be in the past and checkout must follow check-in");
        }
        if (request.getRoomsCount() == null || request.getRoomsCount() < 1 || request.getRoomsCount() > 50) {
            throw new IllegalArgumentException("Room count must be between 1 and 50");
        }
        long nights = ChronoUnit.DAYS.between(request.getCheckInDate(), request.getCheckOutDate());
        if (nights > 365) {
            throw new IllegalArgumentException("Stay cannot exceed 365 nights");
        }
        return nights;
    }
}
