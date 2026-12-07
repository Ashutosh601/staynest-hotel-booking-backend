package com.ashutosh.airBnbApp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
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
        "jwt.secretKey=local-test-signing-secret-that-is-long-enough-for-hs256",
        "stripe.secret.key=sk_test_local-placeholder",
        "stripe.webhook.secret=whsec_local-placeholder"
})
class AirBnbAppApplicationTests {
    @Autowired MockMvc mockMvc;
    @Test
    void contextLoadsAgainstIsolatedInMemoryDatabase() {
    }
}
