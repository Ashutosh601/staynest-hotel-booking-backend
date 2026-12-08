package com.ashutosh.airBnbApp.repository;

import com.ashutosh.airBnbApp.dto.HotelPriceDto;
import com.ashutosh.airBnbApp.entity.Hotel;
import com.ashutosh.airBnbApp.entity.HotelMinPrice;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;

public interface HotelMinPriceRepository extends JpaRepository<HotelMinPrice, Long> {

    @Query("""
            SELECT new com.ashutosh.airBnbApp.dto.HotelPriceDto(m.hotel, AVG(m.price))
            FROM HotelMinPrice m
            WHERE LOWER(m.hotel.city) = LOWER(:city)
                AND m.date >= :startDate AND m.date < :endDate
                AND m.hotel.active = true
                AND EXISTS (
                    SELECT i.id FROM Inventory i
                    WHERE i.hotel = m.hotel AND i.date = m.date AND i.closed = false
                      AND (i.totalCount - i.bookedCount - i.reservedCount) >= :roomsCount
                )
            GROUP BY m.hotel
            HAVING COUNT(DISTINCT m.date) = :dateCount
            ORDER BY MIN(m.hotel.id) ASC
           """)    Page<HotelPriceDto> findHotelsWithAvailableInventory(
            @Param("city") String city,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            @Param("roomsCount") Integer roomsCount,
            @Param("dateCount") Long dateCount,
            Pageable pageable
    );

    Optional<HotelMinPrice> findByHotelAndDate(Hotel hotel, LocalDate date);
}
