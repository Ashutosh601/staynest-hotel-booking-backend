package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.entity.Inventory;
import com.ashutosh.airBnbApp.entity.Room;
import com.ashutosh.airBnbApp.strategy.PricingService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PricingServiceTest {
    private static final LocalDate TODAY = LocalDate.parse("2026-12-07");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void appliesUrgencyOnlyForNearTermDatesAndDoesNotInventHolidays() {
        PricingService service = new PricingService(CLOCK, "", new BigDecimal("0.50"), new BigDecimal("1.50"));
        var urgent = service.calculateBookingPrice(List.of(inventory(TODAY.plusDays(2), 0, "1.00")), 1);
        var distant = service.calculateBookingPrice(List.of(inventory(TODAY.plusDays(8), 0, "1.00")), 1);
        assertEquals(new BigDecimal("115.00"), urgent.totalAmount());
        assertEquals(new BigDecimal("100.00"), distant.totalAmount());
        assertEquals(BigDecimal.ONE, urgent.nights().getFirst().holidayMultiplier());
    }

    @Test
    void appliesConfiguredHolidayAndOccupancyFactorsInThePersistableBreakdown() {
        PricingService service = new PricingService(CLOCK, TODAY.toString(), new BigDecimal("0.50"), new BigDecimal("1.50"));
        var quote = service.calculateBookingPrice(List.of(inventory(TODAY, 9, "1.00")), 2);
        assertEquals(new BigDecimal("300.00"), quote.totalAmount());
        assertEquals(new BigDecimal("1.25"), quote.nights().getFirst().holidayMultiplier());
        assertEquals(new BigDecimal("1.20"), quote.nights().getFirst().occupancyMultiplier());
    }

    @Test
    void countsActiveReservationsWhenCalculatingOccupancy() {
        PricingService service = new PricingService(CLOCK, "", new BigDecimal("0.50"), new BigDecimal("1.50"));
        Inventory night = inventory(TODAY.plusDays(10), 0, "1.00");
        night.setReservedCount(9);

        var quote = service.calculateBookingPrice(List.of(night), 1);

        assertEquals(new BigDecimal("120.00"), quote.totalAmount());
        assertEquals(new BigDecimal("1.20"), quote.nights().getFirst().occupancyMultiplier());
    }

    @Test
    void capsMultipliersAtConfiguredBoundsAndRoundsTheQuote() {
        PricingService high = new PricingService(CLOCK, TODAY.toString(), new BigDecimal("0.50"), new BigDecimal("1.50"));
        var highQuote = high.calculateBookingPrice(List.of(inventory(TODAY.plusDays(1), 9, "2.00")), 1);
        assertEquals(new BigDecimal("150.00"), highQuote.totalAmount());
        assertEquals(new BigDecimal("150.00"), highQuote.nights().getFirst().maximumPrice());

        PricingService low = new PricingService(CLOCK, "", new BigDecimal("0.50"), new BigDecimal("1.50"));
        var lowQuote = low.calculateBookingPrice(List.of(inventory(TODAY.plusDays(10), 0, "0.10")), 1);
        assertEquals(new BigDecimal("50.00"), lowQuote.totalAmount());
    }

    private static Inventory inventory(LocalDate date, int booked, String surge) {
        Room room = new Room();
        room.setBasePrice(new BigDecimal("100.00"));
        room.setType("standard");
        Inventory inventory = new Inventory();
        inventory.setRoom(room);
        inventory.setDate(date);
        inventory.setTotalCount(10);
        inventory.setBookedCount(booked);
        inventory.setReservedCount(0);
        inventory.setSurgeFactor(new BigDecimal(surge));
        return inventory;
    }
}
