package com.ashutosh.airBnbApp.repository;

import com.ashutosh.airBnbApp.entity.Booking;
import com.ashutosh.airBnbApp.entity.Hotel;
import com.ashutosh.airBnbApp.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Booking> findByPaymentSessionId(String sessionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"hotel", "room", "user"})
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findWithPaymentDataByIdForUpdate(@Param("id") Long id);

    @EntityGraph(attributePaths = {"hotel", "room", "user"})
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findWithPaymentDataById(@Param("id") Long id);

    @Query(value = "SELECT * FROM booking WHERE booking_status IN ('RESERVED','GUESTS_ADDED','PAYMENTS_PENDING') AND expires_at <= :now ORDER BY expires_at, id LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<Booking> lockExpiredReservations(@Param("now") LocalDateTime now, @Param("batchSize") int batchSize);

    List<Booking> findByHotel(Hotel hotel);

    List<Booking> findByHotelAndCreatedAtBetween(Hotel hotel, LocalDateTime startDateTime, LocalDateTime endDateTime);

    List<Booking> findByUser(User user);
}
