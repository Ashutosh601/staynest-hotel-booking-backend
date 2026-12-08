package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.config.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class CorrelationIdFilterTest {
    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void acceptsBoundedSafeIdAndClearsThreadContextAfterRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader(CorrelationIdFilter.HEADER, "booking-123.safe");
        filter.doFilter(request, response, (req, res) ->
                assertEquals("booking-123.safe", MDC.get(CorrelationIdFilter.MDC_KEY)));

        assertEquals("booking-123.safe", response.getHeader(CorrelationIdFilter.HEADER));
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void replacesUnsafeIncomingIdWithGeneratedSafeId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader(CorrelationIdFilter.HEADER, "bad\r\nid");

        filter.doFilter(request, response, (req, res) -> { });

        String generated = response.getHeader(CorrelationIdFilter.HEADER);
        assertNotNull(generated);
        assertTrue(generated.matches("[0-9a-f-]{36}"));
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }
}
