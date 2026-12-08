package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.entity.Inventory;
import com.ashutosh.airBnbApp.repository.InventoryRepository;
import com.ashutosh.airBnbApp.service.OutboxClaimService;
import com.ashutosh.airBnbApp.service.OutboxService;
import com.ashutosh.airBnbApp.service.PaymentReconciliationService;
import com.ashutosh.airBnbApp.service.BookingStateTransitions;
import com.ashutosh.airBnbApp.service.BookingService;
import com.ashutosh.airBnbApp.service.OutboxDeliveryService;
import com.ashutosh.airBnbApp.service.ReservationExpirationJob;
import com.ashutosh.airBnbApp.service.InventoryService;
import com.ashutosh.airBnbApp.dto.HotelSearchRequest;
import com.ashutosh.airBnbApp.repository.BookingRepository;
import com.ashutosh.airBnbApp.repository.PaymentReconciliationRepository;
import com.ashutosh.airBnbApp.repository.OutboxEventRepository;
import com.ashutosh.airBnbApp.repository.UserRepository;
import com.ashutosh.airBnbApp.entity.User;
import com.ashutosh.airBnbApp.entity.Booking;
import com.ashutosh.airBnbApp.entity.enums.BookingStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import com.sun.net.httpserver.HttpServer;
import com.stripe.model.Event;
import com.stripe.net.ApiResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=${STAYNEST_TEST_DATABASE_URL:jdbc:postgresql://127.0.0.1:55432/staynest_it}",
        "spring.datasource.username=${STAYNEST_TEST_DATABASE_USERNAME:staynest_test_admin}",
        "spring.datasource.password=${STAYNEST_TEST_DATABASE_PASSWORD:}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secretKey=local-postgres-integration-test-key-at-least-32-bytes",
        "payment.reconciliation.enabled=false",
        "staynest.outbox.enabled=false",
        "booking.expiration.scheduler.enabled=false",
        "stripe.secret.key=sk_test_integration_placeholder",
        "stripe.webhook.secret=whsec_integration_placeholder"
})
@EnabledIfSystemProperty(named = "staynest.postgres.it", matches = "true")
class PostgreSqlIntegrationTest {
    private static final int TRIALS = 20;
    private static final int ROOM_CAPACITY = 1;

    @Autowired JdbcTemplate jdbc;
    @Autowired InventoryRepository inventoryRepository;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired OutboxService outboxService;
    @Autowired OutboxClaimService outboxClaims;
    @Autowired PaymentReconciliationService paymentReconciliation;
    @Autowired OutboxDeliveryService outboxDelivery;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired ReservationExpirationJob expirationJob;
    @Autowired InventoryService inventoryService;
    @Autowired BookingStateTransitions bookingTransitions;
    @Autowired BookingRepository bookingRepository;
    @Autowired PaymentReconciliationRepository paymentReconciliationRepository;
    @Autowired UserRepository userRepository;
    @Autowired BookingService bookingService;

    private Long roomId;
    private LocalDate firstDate;

    @BeforeEach
    void prepareDedicatedStayNestDatabase() {
        jdbc.execute("TRUNCATE outbox_event, payment_reconciliation, user_roles, booking_guest, stripe_webhook_event, booking, inventory, "
                + "hotel_min_price, guest, room, hotel, app_user RESTART IDENTITY CASCADE");
        jdbc.update("INSERT INTO app_user(email, password, name) VALUES (?, ?, ?)",
                "pg-it@example.invalid", "not-used", "PostgreSQL IT");
        Long ownerId = jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class,
                "pg-it@example.invalid");
        jdbc.update("INSERT INTO hotel(name, city, active, owner_id) VALUES (?, ?, ?, ?)",
                "IT Hotel", "Pune", true, ownerId);
        Long hotelId = jdbc.queryForObject("SELECT id FROM hotel WHERE name = ?", Long.class, "IT Hotel");
        jdbc.update("INSERT INTO room(hotel_id, type, base_price, total_count, capacity) VALUES (?, ?, ?, ?, ?)",
                hotelId, "standard", 10000, ROOM_CAPACITY, 2);
        roomId = jdbc.queryForObject("SELECT id FROM room WHERE hotel_id = ?", Long.class, hotelId);
        firstDate = LocalDate.now().plusDays(30);
        for (int i = 0; i < TRIALS; i++) {
            jdbc.update("INSERT INTO inventory(hotel_id, room_id, date, booked_count, reserved_count, "
                            + "total_count, surge_factor, price, city, closed) VALUES (?, ?, ?, 0, 0, 1, 1, 10000, ?, false)",
                    hotelId, roomId, firstDate.plusDays(i), "Pune");
        }
    }

    @Test
    void flywayAppliesFreshPostgresSchemaAndAdditiveMigration() {
        assertEquals(7, jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history "
                + "WHERE success = true AND version IN ('1', '2', '3', '4', '5', '6', '7')", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_name='booking' AND column_name='expires_at'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_name='booking' AND column_name='pricing_breakdown'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM pg_constraint "
                + "WHERE conname='unique_hotel_room_date'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_name='user_roles'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_name='payment_reconciliation'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_name='outbox_event'", Integer.class));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM pg_constraint "
                + "WHERE conname IN ('ck_room_capacity_positive', 'ck_inventory_counts_valid', "
                + "'ck_inventory_price_valid', 'ck_booking_dates_valid') AND convalidated", Integer.class));
        assertEquals("YES", jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name='payment_reconciliation' AND column_name='payment_session_id'", String.class));
        assertTrue(jdbc.queryForObject("SELECT version()", String.class).startsWith("PostgreSQL"));
    }

    @Test
    void outboxEventsAreDurablyLeasedAndNotClaimedTwice() {
        var saved = outboxService.record("booking", 912L, "BOOKING_TESTED", Map.of("booking_id", 912));
        assertEquals(List.of(saved.getEventId()), outboxClaims.claim(10));
        assertTrue(outboxClaims.claim(10).isEmpty());
        assertEquals(1, jdbc.queryForObject("SELECT attempts FROM outbox_event WHERE event_id = ?",
                Integer.class, saved.getEventId()));
    }

    @Test
    void outboxDeliversToARealLocalHttpConsumerWithAnIdempotencyKey() throws Exception {
        var saved = outboxService.record("booking", 913L, "BOOKING_DELIVERY_TEST", Map.of("booking_id", 913));
        AtomicReference<String> eventHeader = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        HttpServer receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/events", exchange -> {
            eventHeader.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        receiver.start();
        try {
            ReflectionTestUtils.setField(outboxDelivery, "deliveryUrl",
                    "http://127.0.0.1:" + receiver.getAddress().getPort() + "/events");
            outboxDelivery.deliver(saved.getEventId());
        } finally {
            receiver.stop(0);
            ReflectionTestUtils.setField(outboxDelivery, "deliveryUrl", "");
        }
        assertEquals(saved.getEventId().toString(), eventHeader.get());
        assertTrue(requestBody.get().contains("BOOKING_DELIVERY_TEST"));
        assertTrue(outboxEventRepository.findById(saved.getEventId()).orElseThrow().getPublishedAt() != null);
    }

    @Test
    void refundTasksAreDurablyLeasedAndNotClaimedTwice() {
        Long userId = jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class,
                "pg-it@example.invalid");
        Long hotelId = jdbc.queryForObject("SELECT id FROM hotel WHERE name = ?", Long.class, "IT Hotel");
        jdbc.update("INSERT INTO booking(hotel_id, room_id, user_id, rooms_count, check_in_date, "
                        + "check_out_date, booking_status, amount, payment_session_id) "
                        + "VALUES (?, ?, ?, 1, ?, ?, 'REFUND_PENDING', 100, 'cs_test_it')",
                hotelId, roomId, userId, firstDate, firstDate.plusDays(1));
        Long bookingId = jdbc.queryForObject("SELECT id FROM booking WHERE payment_session_id = ?",
                Long.class, "cs_test_it");
        jdbc.update("INSERT INTO payment_reconciliation(booking_id, payment_session_id, idempotency_key) "
                        + "VALUES (?, ?, ?)", bookingId, "cs_test_it", "staynest-refund-it");

        var claimed = paymentReconciliation.claimDue(10);
        assertEquals(1, claimed.size());
        assertEquals(bookingId, claimed.getFirst().bookingId());
        assertTrue(paymentReconciliation.claimDue(10).isEmpty());
        assertEquals("PROCESSING", jdbc.queryForObject(
                "SELECT status FROM payment_reconciliation WHERE booking_id = ?", String.class, bookingId));
    }

    @Test
    void refundStateInventoryTaskAndOutboxCommitAsOneDatabaseWorkflow() {
        Long userId = jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class,
                "pg-it@example.invalid");
        Long hotelId = jdbc.queryForObject("SELECT id FROM hotel WHERE name = ?", Long.class, "IT Hotel");
        jdbc.update("UPDATE inventory SET booked_count = 1 WHERE room_id = ? AND date = ?", roomId, firstDate);
        jdbc.update("INSERT INTO booking(hotel_id, room_id, user_id, rooms_count, check_in_date, "
                        + "check_out_date, booking_status, amount, payment_session_id) "
                        + "VALUES (?, ?, ?, 1, ?, ?, 'CONFIRMED', 100, 'cs_test_refund')",
                hotelId, roomId, userId, firstDate, firstDate.plusDays(1));
        Long bookingId = jdbc.queryForObject("SELECT id FROM booking WHERE payment_session_id = ?",
                Long.class, "cs_test_refund");
        User owner = userRepository.findByEmail("pg-it@example.invalid").orElseThrow();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(owner, "test", owner.getAuthorities()));
        try {
            bookingTransitions.beginRefund(bookingId);
            bookingTransitions.beginRefund(bookingId);
            assertEquals(BookingStatus.REFUND_PENDING,
                    bookingRepository.findById(bookingId).orElseThrow().getBookingStatus());
            assertEquals(0, jdbc.queryForObject("SELECT booked_count FROM inventory WHERE room_id=? AND date=?",
                    Integer.class, roomId, firstDate));
            var task = paymentReconciliationRepository.findByBookingId(bookingId).orElseThrow();
            assertEquals("PENDING", task.getStatus());
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ?",
                    Integer.class, bookingId.toString()));

            bookingTransitions.completeRefund(bookingId, task.getId(), "re_test_confirmed");
            assertEquals(BookingStatus.REFUNDED,
                    bookingRepository.findById(bookingId).orElseThrow().getBookingStatus());
            assertEquals("SUCCEEDED", paymentReconciliationRepository.findById(task.getId()).orElseThrow().getStatus());
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ?",
                    Integer.class, bookingId.toString()));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void paidCompletedWebhookConfirmsOnceAndUnpaidCompletionWaitsForAsyncSuccess() {
        Long bookingId = insertPaymentBooking("cs_paid_it", "PAYMENTS_PENDING", true);
        bookingService.capturePayment(stripeEvent("evt_unpaid_it", "checkout.session.completed",
                "cs_paid_it", "unpaid"));
        assertEquals("PAYMENTS_PENDING", jdbc.queryForObject(
                "SELECT booking_status FROM booking WHERE id=?", String.class, bookingId));
        assertEquals(1, jdbc.queryForObject("SELECT reserved_count FROM inventory WHERE room_id=? AND date=?",
                Integer.class, roomId, firstDate));

        bookingService.capturePayment(stripeEvent("evt_paid_async_it",
                "checkout.session.async_payment_succeeded", "cs_paid_it", "paid"));
        bookingService.capturePayment(stripeEvent("evt_paid_async_it",
                "checkout.session.async_payment_succeeded", "cs_paid_it", "paid"));

        assertEquals("CONFIRMED", jdbc.queryForObject(
                "SELECT booking_status FROM booking WHERE id=?", String.class, bookingId));
        assertEquals(1, jdbc.queryForObject("SELECT booked_count FROM inventory WHERE room_id=? AND date=?",
                Integer.class, roomId, firstDate));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id=? "
                + "AND event_type='BOOKING_CONFIRMED'", Integer.class, bookingId.toString()));
    }

    @Test
    void failedCheckoutWebhookReleasesReservationExactlyOnce() {
        Long bookingId = insertPaymentBooking("cs_failed_it", "PAYMENTS_PENDING", true);
        Event failed = stripeEvent("evt_failed_it", "checkout.session.async_payment_failed",
                "cs_failed_it", "unpaid");

        bookingService.capturePayment(failed);
        bookingService.capturePayment(failed);

        assertEquals("PAYMENT_FAILED", jdbc.queryForObject(
                "SELECT booking_status FROM booking WHERE id=?", String.class, bookingId));
        assertEquals(0, jdbc.queryForObject("SELECT reserved_count FROM inventory WHERE room_id=? AND date=?",
                Integer.class, roomId, firstDate));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id=? "
                + "AND event_type='BOOKING_PAYMENT_FAILED'", Integer.class, bookingId.toString()));
    }

    @Test
    void lateSuccessAfterReservationExpiryCreatesDurableRefundTask() {
        Long bookingId = insertPaymentBooking("cs_late_it", "EXPIRED", false);

        bookingService.capturePayment(stripeEvent("evt_late_success_it", "checkout.session.completed",
                "cs_late_it", "paid"));

        assertEquals("REFUND_PENDING", jdbc.queryForObject(
                "SELECT booking_status FROM booking WHERE id=?", String.class, bookingId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM payment_reconciliation WHERE booking_id=?",
                Integer.class, bookingId));
        assertEquals("staynest-refund-" + bookingId, jdbc.queryForObject(
                "SELECT idempotency_key FROM payment_reconciliation WHERE booking_id=?", String.class, bookingId));
        assertEquals(0, jdbc.queryForObject("SELECT reserved_count FROM inventory WHERE room_id=? AND date=?",
                Integer.class, roomId, firstDate));
    }

    private Long insertPaymentBooking(String sessionId, String status, boolean reserve) {
        Long userId = jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class,
                "pg-it@example.invalid");
        Long hotelId = jdbc.queryForObject("SELECT id FROM hotel WHERE name = ?", Long.class, "IT Hotel");
        if (reserve) jdbc.update("UPDATE inventory SET reserved_count=1 WHERE room_id=? AND date=?", roomId, firstDate);
        jdbc.update("INSERT INTO booking(hotel_id, room_id, user_id, rooms_count, check_in_date, "
                        + "check_out_date, booking_status, amount, payment_session_id, expires_at) "
                        + "VALUES (?, ?, ?, 1, ?, ?, ?, 100, ?, ?)" ,
                hotelId, roomId, userId, firstDate, firstDate.plusDays(1), status, sessionId,
                LocalDateTime.now(Clock.systemUTC()).plusMinutes(5));
        return jdbc.queryForObject("SELECT id FROM booking WHERE payment_session_id=?", Long.class, sessionId);
    }

    private static Event stripeEvent(String eventId, String eventType, String sessionId, String paymentStatus) {
        String payload = """
                {"id":"%s","object":"event","api_version":"2024-12-18.acacia","created":1765000000,
                 "data":{"object":{"id":"%s","object":"checkout.session","payment_status":"%s"}},
                 "livemode":false,"pending_webhooks":1,"type":"%s"}
                """.formatted(eventId, sessionId, paymentStatus, eventType);
        return ApiResource.GSON.fromJson(payload, Event.class);
    }

    @Test
    void dueReservationsReleaseInventoryAndPublishExpiryOnlyOnce() {
        Long userId = jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class,
                "pg-it@example.invalid");
        Long hotelId = jdbc.queryForObject("SELECT id FROM hotel WHERE name = ?", Long.class, "IT Hotel");
        jdbc.update("UPDATE inventory SET reserved_count = 1 WHERE room_id = ? AND date = ?", roomId, firstDate);
        jdbc.update("INSERT INTO booking(hotel_id, room_id, user_id, rooms_count, check_in_date, "
                        + "check_out_date, booking_status, amount, expires_at) "
                        + "VALUES (?, ?, ?, 1, ?, ?, 'RESERVED', 100, ?)",
                hotelId, roomId, userId, firstDate, firstDate.plusDays(1),
                LocalDateTime.now(Clock.systemUTC()).minusMinutes(1));
        Long bookingId = jdbc.queryForObject("SELECT id FROM booking WHERE booking_status='RESERVED'", Long.class);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM booking WHERE id=? AND expires_at <= now()",
                Integer.class, bookingId));
        assertEquals(100, ReflectionTestUtils.getField(expirationJob, "batchSize"));
        ReflectionTestUtils.setField(expirationJob, "clock",
                Clock.offset(Clock.systemUTC(), java.time.Duration.ofDays(1)));
        expirationJob.expireDueReservations();
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT booking_status FROM booking WHERE id=?", String.class, bookingId));
        assertEquals(0, jdbc.queryForObject("SELECT reserved_count FROM inventory WHERE room_id=? AND date=?",
                Integer.class, roomId, firstDate));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id=? AND event_type='BOOKING_EXPIRED'",
                Integer.class, bookingId.toString()));
    }

    @Test
    void hotelSearchIsCaseInsensitiveStableAndRequiresAvailabilityForEveryNight() {
        Long hotelId = jdbc.queryForObject("SELECT id FROM hotel WHERE name = ?", Long.class, "IT Hotel");
        for (int night = 0; night < 2; night++) {
            jdbc.update("INSERT INTO hotel_min_price(hotel_id, date, price) VALUES (?, ?, ?)",
                    hotelId, firstDate.plusDays(night), 10000 + night * 1000);
        }
        HotelSearchRequest request = new HotelSearchRequest();
        request.setCity("pUnE");
        request.setStartDate(firstDate);
        request.setEndDate(firstDate.plusDays(2));
        request.setRoomsCount(1);
        request.setPage(0);
        request.setSize(10);

        var available = inventoryService.searchHotels(request);
        assertEquals(1, available.getTotalElements());
        assertEquals("IT Hotel", available.getContent().getFirst().getName());
        assertEquals(10500.0, available.getContent().getFirst().getPrice());

        jdbc.update("UPDATE inventory SET closed = true WHERE room_id = ? AND date = ?",
                roomId, firstDate.plusDays(1));
        assertTrue(inventoryService.searchHotels(request).isEmpty());
    }

    @Test
    void twentyRepeatedContestsNeverOversellSingleNightInventory() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int trial = 0; trial < TRIALS; trial++) {
                LocalDate date = firstDate.plusDays(trial);
                CountDownLatch firstReserved = new CountDownLatch(1);
                CountDownLatch secondStarted = new CountDownLatch(1);
                CountDownLatch allowFirstCommit = new CountDownLatch(1);
                Future<Boolean> first = pool.submit(() -> attemptReservation(date,
                        true, firstReserved, secondStarted, allowFirstCommit));
                assertTrue(firstReserved.await(5, TimeUnit.SECONDS), "first transaction should hold the row lock");
                Future<Boolean> second = pool.submit(() -> attemptReservation(date,
                        false, firstReserved, secondStarted, allowFirstCommit));
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS), "second transaction should start");
                Thread.sleep(75);
                allowFirstCommit.countDown();
                List<Boolean> outcomes = List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
                assertEquals(1, outcomes.stream().filter(Boolean::booleanValue).count(),
                        "exactly one request may reserve trial " + trial);
                var inventory = jdbc.queryForMap(
                        "SELECT reserved_count, booked_count FROM inventory WHERE room_id = ? AND date = ?",
                        roomId, date);
                assertEquals(1, inventory.get("reserved_count"));
                assertEquals(0, inventory.get("booked_count"));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private boolean attemptReservation(LocalDate date, boolean holdCommit,
                                      CountDownLatch firstReserved, CountDownLatch secondStarted,
                                      CountDownLatch allowFirstCommit) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Boolean success = transaction.execute(status -> {
            if (!holdCommit) secondStarted.countDown();
            List<Inventory> available = inventoryRepository.findAndLockAvailableInventory(
                    roomId, date, date.plusDays(1), 1);
            if (available.size() != 1) return false;
            if (inventoryRepository.initBooking(roomId, date, date.plusDays(1), 1) != 1) return false;
            if (holdCommit) {
                firstReserved.countDown();
                await(allowFirstCommit);
            }
            return true;
        });
        return Boolean.TRUE.equals(success);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test latch timed out");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test thread interrupted", exception);
        }
    }
}
