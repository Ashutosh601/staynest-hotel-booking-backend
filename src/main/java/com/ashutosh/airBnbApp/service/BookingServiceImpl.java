package com.ashutosh.airBnbApp.service;

import com.ashutosh.airBnbApp.dto.BookingDto;
import com.ashutosh.airBnbApp.dto.BookingRequest;
import com.ashutosh.airBnbApp.dto.HotelReportDto;
import com.ashutosh.airBnbApp.entity.*;
import com.ashutosh.airBnbApp.repository.*;
import com.ashutosh.airBnbApp.entity.*;
import com.ashutosh.airBnbApp.entity.enums.BookingStatus;
import com.ashutosh.airBnbApp.exception.ResourceNotFoundException;
import com.ashutosh.airBnbApp.exception.UnAuthorisedException;
import com.ashutosh.airBnbApp.repository.*;
import com.ashutosh.airBnbApp.strategy.PricingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stripe.exception.StripeException;
import com.stripe.model.Event;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.param.RefundCreateParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

import static com.ashutosh.airBnbApp.util.AppUtils.getCurrentUser;

@Service
@Slf4j
@RequiredArgsConstructor
public class BookingServiceImpl implements BookingService{
    private final GuestRepository guestRepository;
    private final ModelMapper modelMapper;

    private final BookingRepository bookingRepository;
    private final HotelRepository hotelRepository;
    private final RoomRepository roomRepository;
    private final InventoryRepository inventoryRepository;
    private final CheckoutService checkoutService;
    private final PricingService pricingService;
    private final StripeWebhookEventRepository webhookEventRepository;
    private final BookingRules bookingRules;
    private final java.time.Clock clock;
    private final PaymentWorkflowService paymentWorkflowService;
    private final ObjectMapper objectMapper;
    private final OutboxService outbox;
    private final BookingStateTransitions stateTransitions;

    @Value("${frontend.url}")
    private String frontendUrl;

    @Override
    @Transactional
    public BookingDto initialiseBooking(BookingRequest bookingRequest) {

        log.info("Initialising booking for hotel : {}, room: {}, date {}-{}", bookingRequest.getHotelId(),
                bookingRequest.getRoomId(), bookingRequest.getCheckInDate(), bookingRequest.getCheckOutDate());

        Hotel hotel = hotelRepository.findById(bookingRequest.getHotelId()).orElseThrow(() ->
                new ResourceNotFoundException("Hotel not found with id: "+bookingRequest.getHotelId()));

        Room room = roomRepository.findById(bookingRequest.getRoomId()).orElseThrow(() ->
                new ResourceNotFoundException("Room not found with id: "+bookingRequest.getRoomId()));

        long daysCount = bookingRules.validateAndCountNights(bookingRequest);
        if (!room.getHotel().getId().equals(hotel.getId())) {
            throw new IllegalArgumentException("The selected room does not belong to this hotel");
        }
        List<Inventory> inventoryList = inventoryRepository.findAndLockAvailableInventory(room.getId(),
                bookingRequest.getCheckInDate(), bookingRequest.getCheckOutDate(), bookingRequest.getRoomsCount());

        if (inventoryList.size() != daysCount) {
            throw new IllegalStateException("Room is not available anymore");
        }

        // Reserve the room/ update the booked count of inventories
        int reservedDays = inventoryRepository.initBooking(room.getId(), bookingRequest.getCheckInDate(),
                bookingRequest.getCheckOutDate(), bookingRequest.getRoomsCount());
        if (reservedDays != daysCount) throw new IllegalStateException("Inventory changed while reserving; retry the booking");

        PricingService.BookingPriceSnapshot priceSnapshot = pricingService.calculateBookingPrice(
                inventoryList, bookingRequest.getRoomsCount());
        String pricingBreakdown;
        try {
            pricingBreakdown = objectMapper.writeValueAsString(priceSnapshot);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not persist booking price breakdown", exception);
        }

        Booking booking = Booking.builder()
                .bookingStatus(BookingStatus.RESERVED)
                .expiresAt(LocalDateTime.now(clock).plusMinutes(10))
                .hotel(hotel)
                .room(room)
                .checkInDate(bookingRequest.getCheckInDate())
                .checkOutDate(bookingRequest.getCheckOutDate())
                .user(getCurrentUser())
                .roomsCount(bookingRequest.getRoomsCount())
                .amount(priceSnapshot.totalAmount())
                .pricingBreakdown(pricingBreakdown)
                .build();

        booking = bookingRepository.save(booking);
        outbox.record("booking", booking.getId(), "BOOKING_RESERVED", java.util.Map.of(
                "booking_id", booking.getId(), "hotel_id", hotel.getId(), "room_id", room.getId(),
                "check_in", booking.getCheckInDate(), "check_out", booking.getCheckOutDate(),
                "rooms", booking.getRoomsCount(), "amount", booking.getAmount()));
        return modelMapper.map(booking, BookingDto.class);
    }

    @Override
    @Transactional
    public BookingDto addGuests(Long bookingId, List<Long> guestIdList) {

        log.info("Adding guests for booking with id: {}", bookingId);

        Booking booking = bookingRepository.findWithPaymentDataByIdForUpdate(bookingId).orElseThrow(() ->
                new ResourceNotFoundException("Booking not found with id: "+bookingId));
        User user = getCurrentUser();

        if (!user.equals(booking.getUser())) {
            throw new UnAuthorisedException("Booking does not belong to this user with id: "+user.getId());
        }

        if (hasBookingExpired(booking)) {
            throw new IllegalStateException("Booking has already expired");
        }

        if(booking.getBookingStatus() != BookingStatus.RESERVED) {
            throw new IllegalStateException("Booking is not under reserved state, cannot add guests");
        }

        for (Long guestId: guestIdList) {
            Guest guest = guestRepository.findById(guestId)
                    .orElseThrow(() -> new ResourceNotFoundException("Guest not found with id: "+guestId));
            if (!user.equals(guest.getUser())) {
                throw new AccessDeniedException("A booking can only include guests owned by the current user");
            }
            booking.getGuests().add(guest);
        }

        booking.setBookingStatus(BookingStatus.GUESTS_ADDED);
        booking = bookingRepository.save(booking);
        return modelMapper.map(booking, BookingDto.class);
    }

    @Override
    public String initiatePayments(Long bookingId) {
        stateTransitions.beginPayment(bookingId);
        Booking booking = bookingRepository.findWithPaymentDataById(bookingId).orElseThrow(
                () -> new ResourceNotFoundException("Booking not found with id: "+bookingId)
        );
        return checkoutService.getCheckoutSession(booking,
                frontendUrl + "/payments/" + bookingId + "/status",
                frontendUrl + "/payments/" + bookingId + "/status");
    }

    @Override
    @Transactional
    public void capturePayment(Event event) {
        if (event.getId() == null || event.getId().isBlank()) {
            throw new IllegalArgumentException("Stripe event ID is required");
        }
        if (webhookEventRepository.existsById(event.getId())) return;
        String eventType = event.getType();
        if ("checkout.session.completed".equals(eventType)
                || "checkout.session.async_payment_succeeded".equals(eventType)) {
            Session session = (Session) event.getDataObjectDeserializer().getObject().orElse(null);
            if (session == null) throw new IllegalStateException("Stripe checkout session payload was not available");
            if (!"paid".equalsIgnoreCase(session.getPaymentStatus())) {
                webhookEventRepository.save(new StripeWebhookEvent(
                        event.getId(), eventType, java.time.Instant.now()));
                return;
            }
            Booking booking = bookingRepository.findByPaymentSessionId(session.getId()).orElseThrow(() ->
                    new ResourceNotFoundException("Booking not found for payment session"));
            stateTransitions.completePayment(booking.getId());
        } else if ("checkout.session.async_payment_failed".equals(eventType)
                || "checkout.session.expired".equals(eventType)) {
            Session session = (Session) event.getDataObjectDeserializer().getObject().orElse(null);
            if (session == null) throw new IllegalStateException("Stripe checkout session payload was not available");
            Booking booking = bookingRepository.findByPaymentSessionId(session.getId()).orElseThrow(() ->
                    new ResourceNotFoundException("Booking not found for payment session"));
            stateTransitions.failPendingPayment(booking.getId(), eventType);
        }
        webhookEventRepository.save(new StripeWebhookEvent(event.getId(), eventType, java.time.Instant.now()));
    }
    @Override
    public void cancelBooking(Long bookingId) {
        paymentWorkflowService.cancelAndRefund(bookingId);
    }

    @Override
    public BookingStatus getBookingStatus(Long bookingId) {
        Booking booking = bookingRepository.findWithPaymentDataById(bookingId).orElseThrow(
                () -> new ResourceNotFoundException("Booking not found with id: "+bookingId)
        );
        User user = getCurrentUser();
        if (!user.equals(booking.getUser())) {
            throw new UnAuthorisedException("Booking does not belong to this user with id: "+user.getId());
        }

        return booking.getBookingStatus();
    }

    @Override
    public List<BookingDto> getAllBookingsByHotelId(Long hotelId) {
        Hotel hotel = hotelRepository.findById(hotelId).orElseThrow(() -> new ResourceNotFoundException("Hotel not " +
                "found with ID: "+hotelId));
        User user = getCurrentUser();

        log.info("Getting all booking for the hotel with ID: {}", hotelId);

        if(!user.equals(hotel.getOwner())) throw new AccessDeniedException("You are not the owner of hotel with id: "+hotelId);

        List<Booking> bookings = bookingRepository.findByHotel(hotel);

        return bookings.stream()
                .map((element) -> modelMapper.map(element, BookingDto.class))
                .collect(Collectors.toList());
    }

    @Override
    public HotelReportDto getHotelReport(Long hotelId, LocalDate startDate, LocalDate endDate) {

        Hotel hotel = hotelRepository.findById(hotelId).orElseThrow(() -> new ResourceNotFoundException("Hotel not " +
                "found with ID: "+hotelId));
        User user = getCurrentUser();

        log.info("Generating report for hotel with ID: {}", hotelId);

        if(!user.equals(hotel.getOwner())) throw new AccessDeniedException("You are not the owner of hotel with id: "+hotelId);

        LocalDateTime startDateTime = startDate.atStartOfDay();
        LocalDateTime endDateTime = endDate.atTime(LocalTime.MAX);

        List<Booking> bookings = bookingRepository.findByHotelAndCreatedAtBetween(hotel, startDateTime, endDateTime);

        Long totalConfirmedBookings = bookings
                .stream()
                .filter(booking -> booking.getBookingStatus() == BookingStatus.CONFIRMED)
                .count();

        BigDecimal totalRevenueOfConfirmedBookings = bookings.stream()
                .filter(booking -> booking.getBookingStatus() == BookingStatus.CONFIRMED)
                .map(Booking::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal avgRevenue = totalConfirmedBookings == 0 ? BigDecimal.ZERO :
                totalRevenueOfConfirmedBookings.divide(BigDecimal.valueOf(totalConfirmedBookings), RoundingMode.HALF_UP);

        return new HotelReportDto(totalConfirmedBookings, totalRevenueOfConfirmedBookings, avgRevenue);
    }

    @Override
    public List<BookingDto> getMyBookings() {
        User user = getCurrentUser();

        return bookingRepository.findByUser(user)
                .stream().
                map((element) -> modelMapper.map(element, BookingDto.class))
                .collect(Collectors.toList());
    }

    public boolean hasBookingExpired(Booking booking) {
        return booking.getExpiresAt() != null && booking.getExpiresAt().isBefore(LocalDateTime.now(clock));
    }
}
