package com.ashutosh.airBnbApp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import com.ashutosh.airBnbApp.entity.User;
import com.ashutosh.airBnbApp.entity.enums.Role;
import com.ashutosh.airBnbApp.repository.UserRepository;
import com.ashutosh.airBnbApp.security.JWTService;
import java.util.Set;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.boot.test.context.SpringBootTest;

@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:staynest_context_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=ROOM",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "payment.reconciliation.enabled=false",
        "staynest.outbox.enabled=false",
        "jwt.secretKey=local-test-signing-secret-that-is-long-enough-for-hs256",
        "stripe.secret.key=sk_test_local-placeholder",
        "stripe.webhook.secret=whsec_local-placeholder"
})
class AirBnbAppApplicationTests {
    @Autowired MockMvc mockMvc;
    @Autowired UserRepository userRepository;
    @Autowired JWTService jwtService;
    @Test
    void contextLoadsAgainstIsolatedInMemoryDatabase() {
    }

    @Test
    void bookingEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/bookings/123/status"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void guestTokenCannotAccessManagerEndpoints() throws Exception {
        User guest = new User();
        guest.setEmail("security-guest@example.invalid");
        guest.setName("Security Guest");
        guest.setPassword("not-used");
        guest.setRoles(Set.of(Role.GUEST));
        guest = userRepository.save(guest);
        String token = jwtService.generateAccessToken(guest);

        mockMvc.perform(get("/admin/hotels").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void swaggerOpenApiIsPublicButUnmatchedRoutesAreDenied() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        mockMvc.perform(get("/unmapped-sensitive-route")).andExpect(status().is4xxClientError());
    }
}
