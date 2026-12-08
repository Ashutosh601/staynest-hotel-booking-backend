package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.intelligence.IntelligenceClient;
import com.ashutosh.airBnbApp.intelligence.IntelligenceUnavailableException;
import com.ashutosh.airBnbApp.intelligence.PriceSuggestionRequest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.MDC;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntelligenceClientTest {
    @Test
    void sendsAuthenticatedRequestAndAcceptsOnlyAdvisoryResponse() throws Exception {
        AtomicReference<String> token = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> correlationId = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/prices/suggest", exchange -> {
            token.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            correlationId.set(exchange.getRequestHeaders().getFirst("X-Correlation-ID"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {"multiplier":1.1,"model_version":"synthetic-rf-v1","advisory_only":true,"reasons":["bounded"]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            IntelligenceClient client = new IntelligenceClient(RestClient.builder(), true, baseUrl,
                    "shared-test-secret", Duration.ofSeconds(1), Duration.ofSeconds(2));
            MDC.put("correlationId", "test-correlation-123");
            var result = client.suggestPrice(new PriceSuggestionRequest(LocalDate.of(2027, 1, 10), 30, 0.7));
            assertEquals(1.1, result.multiplier());
            assertEquals("synthetic-rf-v1", result.modelVersion());
            assertTrue(result.advisoryOnly());
            assertEquals("shared-test-secret", token.get());
            assertEquals("test-correlation-123", correlationId.get());
            assertTrue(body.get().contains("\"target_date\":\"2027-01-10\""), body.get());
        } finally {
            MDC.remove("correlationId");
            server.stop(0);
        }
    }

    @Test
    void requiresSecretWhenEnabledAndReturnsUnavailableWhenDisabled() {
        assertThrows(IllegalStateException.class, () -> new IntelligenceClient(RestClient.builder(), true,
                "http://127.0.0.1", " ", Duration.ofSeconds(1), Duration.ofSeconds(1)));
        IntelligenceClient disabled = new IntelligenceClient(RestClient.builder(), false,
                "http://127.0.0.1", "", Duration.ofSeconds(1), Duration.ofSeconds(1));
        assertThrows(IntelligenceUnavailableException.class, () -> disabled.suggestPrice(
                new PriceSuggestionRequest(LocalDate.of(2027, 1, 10), 30, 0.7)));
    }

    @Test
    void retriesMalformedResponseThenReturnsNeutralFallback() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = server(exchange -> {
            requests.incrementAndGet();
            respond(exchange, 200, "{not-json");
        });
        try {
            var client = client(server, Duration.ofSeconds(1), 2, 3, Duration.ofSeconds(5), System::nanoTime);
            var response = client.suggestPrice(request());
            assertEquals(2, requests.get());
            assertEquals(1.0, response.multiplier());
            assertEquals("java-neutral-fallback", response.modelVersion());
            assertTrue(response.advisoryOnly());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void circuitOpensDuringOutageAndAutomaticallyRecoversAfterCooldown() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AtomicBoolean healthy = new AtomicBoolean(false);
        AtomicLong ticker = new AtomicLong(100);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        HttpServer server = server(exchange -> {
            requests.incrementAndGet();
            if (healthy.get()) respond(exchange, 200, validResponse());
            else respond(exchange, 503, "unavailable");
        });
        try {
            var client = client(server, Duration.ofSeconds(1), 2, 1, Duration.ofSeconds(5), ticker::get,
                    metrics);
            assertEquals("java-neutral-fallback", client.suggestPrice(request()).modelVersion());
            assertEquals(2, requests.get(), "the first request makes one bounded retry");

            assertEquals("java-neutral-fallback", client.suggestPrice(request()).modelVersion());
            assertEquals(2, requests.get(), "open circuit must not call the failing service");

            healthy.set(true);
            ticker.addAndGet(Duration.ofSeconds(5).toNanos() + 1);
            var recovered = client.suggestPrice(request());
            assertEquals("synthetic-rf-v1", recovered.modelVersion());
            assertEquals(3, requests.get(), "one half-open probe reaches the recovered service");
            assertEquals("synthetic-rf-v1", client.suggestPrice(request()).modelVersion());
            assertEquals(4, requests.get(), "success closes the circuit");
            assertEquals(2.0, metrics.counter("staynest.intelligence.fallbacks").count());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readTimeoutIsBoundedAndFallsBackAfterConfiguredAttempts() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = server(exchange -> {
            requests.incrementAndGet();
            try {
                Thread.sleep(250);
                respond(exchange, 200, validResponse());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (java.io.IOException ignored) {
                // The test client has timed out and closed its side of the local connection.
            }
        });
        try {
            var client = client(server, Duration.ofMillis(50), 2, 3,
                    Duration.ofSeconds(5), System::nanoTime);
            long started = System.nanoTime();
            var response = client.suggestPrice(request());
            long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
            assertEquals("java-neutral-fallback", response.modelVersion());
            assertEquals(2, requests.get());
            assertTrue(elapsedMillis < 1_000, "read timeout should bound each downstream attempt");
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer server(com.sun.net.httpserver.HttpHandler handler) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "staynest-intelligence-test-http");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/api/v1/prices/suggest", handler);
        server.start();
        return server;
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws java.io.IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private static IntelligenceClient client(HttpServer server, Duration readTimeout, int attempts,
                                             int threshold, Duration openDuration,
                                             java.util.function.LongSupplier ticker) {
        return client(server, readTimeout, attempts, threshold, openDuration, ticker,
                new SimpleMeterRegistry());
    }

    private static IntelligenceClient client(HttpServer server, Duration readTimeout, int attempts,
                                             int threshold, Duration openDuration,
                                             java.util.function.LongSupplier ticker,
                                             SimpleMeterRegistry metrics) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        return new IntelligenceClient(RestClient.builder(), true, baseUrl, "shared-test-secret",
                Duration.ofSeconds(1), readTimeout, attempts, threshold, openDuration, ticker, metrics);
    }

    private static PriceSuggestionRequest request() {
        return new PriceSuggestionRequest(LocalDate.of(2027, 1, 10), 30, 0.7);
    }

    private static String validResponse() {
        return """
                {"multiplier":1.1,"model_version":"synthetic-rf-v1","advisory_only":true,"reasons":["bounded"]}
                """;
    }
}
