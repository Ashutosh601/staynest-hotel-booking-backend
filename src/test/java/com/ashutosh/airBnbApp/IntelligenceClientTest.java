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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntelligenceClientTest {
    @Test
    void sendsAuthenticatedRequestAndAcceptsOnlyAdvisoryResponse() throws Exception {
        AtomicReference<String> token = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/prices/suggest", exchange -> {
            token.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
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
            var result = client.suggestPrice(new PriceSuggestionRequest(LocalDate.of(2027, 1, 10), 30, 0.7));
            assertEquals(1.1, result.multiplier());
            assertEquals("synthetic-rf-v1", result.modelVersion());
            assertTrue(result.advisoryOnly());
            assertEquals("shared-test-secret", token.get());
            assertTrue(body.get().contains("\"target_date\":\"2027-01-10\""), body.get());
        } finally {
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
}
