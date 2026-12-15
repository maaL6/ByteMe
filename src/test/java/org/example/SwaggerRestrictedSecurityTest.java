package org.example;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.example.config.SecurityConfiguration;
import org.example.controller.FoodController;
import org.example.platform.security.LoginRateLimiter;
import org.example.service.FoodService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(FoodController.class)
@ActiveProfiles("test")
@Import(SecurityConfiguration.class)
@TestPropertySource(properties = "app.security.swagger-public=false")
class SwaggerRestrictedSecurityTest {

    @Autowired MockMvc http;
    @MockitoBean FoodService foods;
    @MockitoBean JwtDecoder decoder;
    @MockitoBean LoginRateLimiter limiter;

    @BeforeEach
    void tokens() {
        for (String role : new String[]{"CUSTOMER", "EMPLOYEE", "ADMIN"}) {
            when(decoder.decode(role)).thenReturn(Jwt.withTokenValue(role)
                    .header("alg", "RS256")
                    .subject("4")
                    .claim("role", role)
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(300))
                    .build());
        }
    }

    @Test
    void swaggerAndApiDocsAreBlockedForAnonymousCustomerAndEmployeeWhenRestricted() throws Exception {
        for (String path : new String[]{
                "/swagger-ui/index.html",
                "/swagger-ui/oauth2-redirect.html",
                "/openapi.yaml",
                "/v3/api-docs",
                "/v3/api-docs/swagger-config"
        }) {
            http.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().exists("Content-Security-Policy"));
            for (String role : new String[]{"CUSTOMER", "EMPLOYEE"}) {
                http.perform(get(path).header("Authorization", "Bearer " + role))
                        .andExpect(status().isForbidden())
                        .andExpect(header().exists("Content-Security-Policy"));
            }
        }
    }

    @Test
    void adminPassesAuthorizationForSwaggerAndOpenApiWhenRestricted() throws Exception {
        http.perform(get("/openapi.yaml").header("Authorization", "Bearer ADMIN"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy",
                        "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"));

        http.perform(get("/swagger-ui/index.html").header("Authorization", "Bearer ADMIN"))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(result -> {
                    int status = result.getResponse().getStatus();
                    assertNotEquals(401, status);
                    assertNotEquals(403, status);
                });

        http.perform(get("/v3/api-docs").header("Authorization", "Bearer ADMIN"))
                .andExpect(header().string("Content-Security-Policy",
                        "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
                .andExpect(result -> {
                    int status = result.getResponse().getStatus();
                    assertNotEquals(401, status);
                    assertNotEquals(403, status);
                });
    }
}
