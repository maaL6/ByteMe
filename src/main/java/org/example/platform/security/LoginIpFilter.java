package org.example.platform.security;

import java.io.IOException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.filter.OncePerRequestFilter;
import org.example.common.ApiError;

public final class LoginIpFilter extends OncePerRequestFilter {
    private static final String LOGIN_PATH = "/api/auth/token";
    private static final String REGISTER_PATH = "/api/auth/register";

    private final LoginRateLimiter limiter;
    private final ObjectMapper json;

    public LoginIpFilter(LoginRateLimiter limiter, ObjectMapper json) {
        this.limiter = limiter;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest r) {
        if (!"POST".equals(r.getMethod())) {
            return true;
        }
        String path = applicationPath(r);
        return !LOGIN_PATH.equals(path) && !REGISTER_PATH.equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest r, HttpServletResponse s, FilterChain chain)
            throws ServletException, IOException {
        boolean isRegister = REGISTER_PATH.equals(applicationPath(r));
        try {
            if (isRegister) {
                limiter.registerIp(r.getRemoteAddr());
            } else {
                limiter.ip(r.getRemoteAddr());
            }
        } catch (LoginRateLimiter.LimitExceeded e) {
            s.setStatus(429);
            s.setContentType("application/json;charset=UTF-8");
            s.setHeader("Retry-After", Long.toString(e.retryAfter()));
            s.setHeader("Cache-Control", "no-store");
            String code = isRegister ? "REGISTER_RATE_LIMITED" : "LOGIN_RATE_LIMITED";
            String message = isRegister ? "Vượt giới hạn đăng ký." : "Vượt giới hạn đăng nhập.";
            json.writeValue(s.getOutputStream(), new ApiError(429, code, message, r.getRequestURI()));
            return;
        }
        chain.doFilter(r, s);
    }

    private static String applicationPath(HttpServletRequest r) {
        String servletPath = r.getServletPath();
        if (servletPath != null && !servletPath.isEmpty()) {
            return servletPath;
        }
        String uri = r.getRequestURI();
        String ctx = r.getContextPath();
        if (uri != null && ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri != null ? uri : "";
    }
}
