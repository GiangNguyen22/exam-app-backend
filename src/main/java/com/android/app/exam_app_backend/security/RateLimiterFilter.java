package com.android.app.exam_app_backend.security;

import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

@Component
public class RateLimiterFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterFilter.class);
    private static final long WINDOW_MS = 60_000L;

    private final SecurityStateStore securityStateStore;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.security.rate-limit.login-per-minute:20}")
    private int maxRequestsPerMinute;

    public RateLimiterFilter(SecurityStateStore securityStateStore) {
        this.securityStateStore = securityStateStore;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();

        // Apply rate limiting on /api/auth/login, /api/auth/refresh, and /api/auth/mfa/verify-login
        if (path.startsWith("/api/auth/login")
                || path.startsWith("/api/auth/refresh")
                || path.startsWith("/api/auth/mfa/verify-login")) {
            String clientIp = getClientIp(request);
            long currentCount = securityStateStore.incrementRateLimit(clientIp, WINDOW_MS);
            if (currentCount > maxRequestsPerMinute) {
                log.warn("Rate limit exceeded for IP={} path={} count={}", clientIp, path, currentCount);
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding("UTF-8");

                ApiResponse<Void> apiResponse = ApiResponse.<Void>builder()
                        .success(false)
                        .code(HttpStatus.TOO_MANY_REQUESTS.value())
                        .message("Quá nhiều yêu cầu. Vui lòng thử lại sau 1 phút.")
                        .data(null)
                        .build();

                response.getWriter().write(objectMapper.writeValueAsString(apiResponse));
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private String getClientIp(HttpServletRequest request) {
        String xfHeader = request.getHeader("X-Forwarded-For");
        if (xfHeader != null && !xfHeader.isEmpty()) {
            return xfHeader.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    public void clearCounts() {
        securityStateStore.clearRateLimits();
    }
}
