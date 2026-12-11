package org.example.consistency;

import org.example.TestAuthKeys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ADR-01: /actuator/prometheus chỉ trả lời tiến trình cùng máy; ADR-06: metrics cache đăng nhập có mặt. */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("test")
class MetricsEndpointAccessTest {
    static { AbstractIntegrationTest.MYSQL.isRunning(); }

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", AbstractIntegrationTest.MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", AbstractIntegrationTest.MYSQL::getUsername);
        properties.add("spring.datasource.password", AbstractIntegrationTest.MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    @Autowired MockMvc http;

    @Test void prometheusOnlyFromLoopback() throws Exception {
        http.perform(get("/actuator/prometheus").with(r -> { r.setRemoteAddr("127.0.0.1"); return r; }))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("hikaricp_connections_pending")))
                .andExpect(content().string(containsString("byteme_auth_verified_cache_total")));
        http.perform(get("/actuator/prometheus").with(r -> { r.setRemoteAddr("::1"); return r; }))
                .andExpect(status().isOk());
        for (String remote : new String[] {"10.0.0.7", "192.168.1.20", "203.0.113.9"}) {
            http.perform(get("/actuator/prometheus").with(r -> { r.setRemoteAddr(remote); return r; }))
                    .andExpect(status().is4xxClientError());
        }
        // Endpoint actuator khác vẫn đóng.
        http.perform(get("/actuator/env").with(r -> { r.setRemoteAddr("127.0.0.1"); return r; }))
                .andExpect(status().is4xxClientError());
        http.perform(post("/actuator/prometheus").with(r -> { r.setRemoteAddr("10.0.0.7"); return r; }))
                .andExpect(status().is4xxClientError());
    }
}
