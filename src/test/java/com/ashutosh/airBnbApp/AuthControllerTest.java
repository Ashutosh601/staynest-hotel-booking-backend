package com.ashutosh.airBnbApp;

import com.ashutosh.airBnbApp.controller.AuthController;
import com.ashutosh.airBnbApp.dto.LoginDto;
import com.ashutosh.airBnbApp.security.AuthService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthControllerTest {
    @Test
    void refreshCookieIsHttpOnlySecureScopedAndSameSiteStrict() {
        AuthService auth = mock(AuthService.class);
        when(auth.login(any())).thenReturn(new String[]{"access-token", "refresh-token"});
        AuthController controller = new AuthController(auth);
        ReflectionTestUtils.setField(controller, "refreshCookieSecure", true);
        ReflectionTestUtils.setField(controller, "refreshTokenSeconds", 3600);
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.login(new LoginDto(), new MockHttpServletRequest(), response);

        Cookie cookie = response.getCookie("refreshToken");
        assertNotNull(cookie);
        assertTrue(cookie.isHttpOnly());
        assertTrue(cookie.getSecure());
        assertEquals("/api/v1/auth/refresh", cookie.getPath());
        assertEquals(3600, cookie.getMaxAge());
        assertEquals("Strict", cookie.getAttribute("SameSite"));
    }
}
