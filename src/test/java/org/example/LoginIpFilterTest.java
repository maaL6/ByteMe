package org.example;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.example.platform.security.LoginIpFilter;
import org.example.platform.security.LoginRateLimiter;
import static org.junit.jupiter.api.Assertions.*;

class LoginIpFilterTest {
    @Test void countsMalformedBodiesBeforeControllerAndDoesNotTrustForwardedIp() throws Exception {
        var filter = new LoginIpFilter(new LoginRateLimiter(Clock.systemUTC(),10,100,900),new ObjectMapper());
        var calls = new AtomicInteger();
        for (int i=0;i<101;i++) {
            var request = new MockHttpServletRequest("POST","/api/auth/token");
            request.setServletPath("/api/auth/token");
            request.setRemoteAddr("127.0.0.9");
            request.addHeader("X-Forwarded-For","192.0.2."+i);
            request.setContent("{bad".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var response = new MockHttpServletResponse();
            filter.doFilter(request,response,(r,s)->calls.incrementAndGet());
            assertEquals(i<100?200:429,response.getStatus());
            if(i==100) {
                assertTrue(Long.parseLong(response.getHeader("Retry-After"))>0);
                assertEquals("no-store",response.getHeader("Cache-Control"));
            }
        }
        assertEquals(100,calls.get());
    }

    @Test void registerIpLimitReturns429WithRetryAfterWithoutBlockingLoginOrTrustingForwardedFor() throws Exception {
        var filter = new LoginIpFilter(new LoginRateLimiter(Clock.systemUTC(), 10, 100, 900), new ObjectMapper());
        var calls = new AtomicInteger();
        for (int i = 0; i < 31; i++) {
            var request = new MockHttpServletRequest("POST", "/api/auth/register");
            request.setServletPath("/api/auth/register");
            request.setRemoteAddr("198.51.100.10");
            request.addHeader("X-Forwarded-For", "203.0.113." + i);
            request.setContent("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (r, s) -> calls.incrementAndGet());
            assertEquals(i < 30 ? 200 : 429, response.getStatus(), "Registration attempt " + i);
            if (i == 30) {
                assertTrue(Long.parseLong(response.getHeader("Retry-After")) > 0);
                assertEquals("no-store", response.getHeader("Cache-Control"));
                assertTrue(response.getContentAsString().contains("\"REGISTER_RATE_LIMITED\""));
            }
        }
        assertEquals(30, calls.get());

        // Login from same IP must remain unaffected after registration IP quota exhaustion
        var loginRequest = new MockHttpServletRequest("POST", "/api/auth/token");
        loginRequest.setServletPath("/api/auth/token");
        loginRequest.setRemoteAddr("198.51.100.10");
        var loginResponse = new MockHttpServletResponse();
        filter.doFilter(loginRequest, loginResponse, (r, s) -> calls.incrementAndGet());
        assertEquals(200, loginResponse.getStatus());
        assertEquals(31, calls.get());
    }
}
