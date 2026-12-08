package com.ashutosh.airBnbApp.strategy;

import com.ashutosh.airBnbApp.entity.Inventory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class PricingService {
    private static final BigDecimal OCCUPANCY_UPLIFT = new BigDecimal("1.20");
    private static final BigDecimal URGENCY_UPLIFT = new BigDecimal("1.15");
    private static final BigDecimal HOLIDAY_UPLIFT = new BigDecimal("1.25");

    private final Clock clock;
    private final Set<LocalDate> holidays;
    private final BigDecimal minimumMultiplier;
    private final BigDecimal maximumMultiplier;
    private final PricingStrategy composedStrategy;

    public PricingService(
            Clock clock,
            @Value("${staynest.pricing.holidays:}") String holidayDates,
            @Value("${staynest.pricing.minimum-multiplier:0.50}") BigDecimal minimumMultiplier,
            @Value("${staynest.pricing.maximum-multiplier:1.50}") BigDecimal maximumMultiplier) {
        this.clock = clock;
        this.holidays = Arrays.stream(holidayDates.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(LocalDate::parse)
                .collect(Collectors.toUnmodifiableSet());
        if (minimumMultiplier.signum() <= 0 || maximumMultiplier.compareTo(minimumMultiplier) < 0) {
            throw new IllegalArgumentException("Pricing bounds must be positive and ordered");
        }
        this.minimumMultiplier = minimumMultiplier;
        this.maximumMultiplier = maximumMultiplier;
        PricingStrategy strategy = new BasePricingStrategy();
        strategy = new SurgePricingStrategy(strategy);
        strategy = new OccupancyPricingStrategy(strategy);
        strategy = new UrgencyPricingStrategy(strategy, clock);
        this.composedStrategy = new HolidayPricingStrategy(strategy, holidays);
    }

    public BigDecimal calculateDynamicPricing(Inventory inventory) {
        return calculateBreakdown(inventory).finalPrice();
    }

    public List<NightlyPriceBreakdown> calculateBreakdowns(List<Inventory> inventory) {
        return inventory.stream().map(this::calculateBreakdown).toList();
    }

    public BigDecimal calculateTotalPrice(List<Inventory> inventory) {
        return inventory.stream()
                .map(this::calculateDynamicPricing)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BookingPriceSnapshot calculateBookingPrice(List<Inventory> inventory, int roomCount) {
        if (roomCount < 1 || inventory.isEmpty()) {
            throw new IllegalArgumentException("A booking quote requires nights and a positive room count");
        }
        List<NightlyPriceBreakdown> nights = calculateBreakdowns(inventory);
        BigDecimal perRoom = nights.stream().map(NightlyPriceBreakdown::finalPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new BookingPriceSnapshot(roomCount, nights,
                perRoom.multiply(BigDecimal.valueOf(roomCount)).setScale(2, RoundingMode.HALF_UP));
    }

    private NightlyPriceBreakdown calculateBreakdown(Inventory inventory) {
        if (inventory.getTotalCount() == null || inventory.getTotalCount() < 1) {
            throw new IllegalArgumentException("Inventory capacity must be positive for pricing");
        }
        BigDecimal base = inventory.getRoom().getBasePrice();
        BigDecimal surge = inventory.getSurgeFactor();
        int occupied = inventory.getBookedCount() + inventory.getReservedCount();
        BigDecimal occupancy = (double) occupied / inventory.getTotalCount() > 0.8
                ? OCCUPANCY_UPLIFT : BigDecimal.ONE;
        LocalDate today = LocalDate.now(clock);
        BigDecimal urgency = !inventory.getDate().isBefore(today)
                && inventory.getDate().isBefore(today.plusDays(7)) ? URGENCY_UPLIFT : BigDecimal.ONE;
        BigDecimal holiday = holidays.contains(inventory.getDate()) ? HOLIDAY_UPLIFT : BigDecimal.ONE;
        BigDecimal uncapped = composedStrategy.calculatePrice(inventory);
        BigDecimal minimum = base.multiply(minimumMultiplier).setScale(2, RoundingMode.HALF_UP);
        BigDecimal maximum = base.multiply(maximumMultiplier).setScale(2, RoundingMode.HALF_UP);
        BigDecimal bounded = uncapped.max(minimum).min(maximum).setScale(2, RoundingMode.HALF_UP);
        return new NightlyPriceBreakdown(inventory.getDate(), inventory.getRoom().getType(), base, surge,
                occupancy, urgency, holiday, uncapped.setScale(2, RoundingMode.HALF_UP), minimum, maximum, bounded);
    }

    public record NightlyPriceBreakdown(
            LocalDate date,
            String roomType,
            BigDecimal basePrice,
            BigDecimal surgeFactor,
            BigDecimal occupancyMultiplier,
            BigDecimal urgencyMultiplier,
            BigDecimal holidayMultiplier,
            BigDecimal uncappedPrice,
            BigDecimal minimumPrice,
            BigDecimal maximumPrice,
            BigDecimal finalPrice) {
    }

    public record BookingPriceSnapshot(
            int roomCount,
            List<NightlyPriceBreakdown> nights,
            BigDecimal totalAmount) {
    }
}
