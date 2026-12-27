package com.estebanmm13.pytra_api.auth.security;

import com.estebanmm13.pytra_api.error.ApiErrorResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory, per-instance abuse protection for the public endpoints; extra requests get 429. Per client IP and
 * endpoint, in each fixed one-minute window: at most {@value #MAX_REQUESTS} POSTs to the auth ones, and at most
 * {@value #MAX_THUMBNAILS} cover thumbnails (each uncached one costs a download, a decode and a resize; the web
 * falls back to the original cover when one is refused).
 * <p>
 * Path: matched on {@link RequestPaths#pathWithinApplication} (servletPath + pathInfo), not on
 * {@code getRequestURI()}: ForwardedHeaderFilter rewrites the URI from the client-supplied X-Forwarded-Prefix,
 * and the raw URI is not percent-decoded, so either would let a caller dodge the limit.
 * <p>
 * Client IP: see {@link #clientIp}.
 * <p>
 * Registered as a plain servlet filter (lowest precedence), i.e. after the Spring Security chain, so CORS
 * headers are already on the response and the browser can read the 429.
 */
@Slf4j
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    static final int MAX_REQUESTS = 5;
    static final int MAX_THUMBNAILS = 300;
    static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int CLEANUP_THRESHOLD = 10_000;
    private static final String X_FORWARDED_FOR = "X-Forwarded-For";

    private static final Set<String> LIMITED_PATHS = Set.of(
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/resend-verification",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/demo"
    );
    private static final String THUMBNAIL_PATH = "/api/v1/covers/thumb";

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public AuthRateLimitFilter() {
        this(Clock.systemUTC());
    }

    AuthRateLimitFilter(Clock clock) {
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return maxRequests(request) == null;
    }

    /** Requests allowed per window for this method and path; null when they are not limited. */
    private static Integer maxRequests(HttpServletRequest request) {
        String path = RequestPaths.pathWithinApplication(request);
        if ("POST".equalsIgnoreCase(request.getMethod()) && LIMITED_PATHS.contains(path)) {
            return MAX_REQUESTS;
        }
        if ("GET".equalsIgnoreCase(request.getMethod()) && THUMBNAIL_PATH.equals(path)) {
            return MAX_THUMBNAILS;
        }
        return null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String path = RequestPaths.pathWithinApplication(request);
        String key = path + "|" + clientIp(request);
        if (!tryAcquire(key, maxRequests(request))) {
            log.warn("Rate limit exceeded on {}", path);
            response.setHeader("Retry-After", String.valueOf(WINDOW.toSeconds()));
            ApiErrorResponses.write(response, HttpStatus.TOO_MANY_REQUESTS, "Too many requests", LocalDateTime.now(clock));
            return;
        }
        filterChain.doFilter(request, response);
    }

    /**
     * The client IP used as the rate-limit key.
     * <p>
     * Assumption: the app is only reachable through Railway's proxy, which appends the address of the peer it
     * received the connection from to X-Forwarded-For. Everything to the left of that entry comes from the client
     * and can be forged, so the right-most entry is the only trustworthy one. (ForwardedHeaderFilter's
     * {@code getRemoteAddr()} is the left-most entry, i.e. client-controlled, so it is not used.)
     * <p>
     * ForwardedHeaderFilter hides the X-Forwarded-* headers from the request it wraps, so they are read from the
     * original container request. Without the header (local runs, tests) the socket peer address is used.
     */
    static String clientIp(HttpServletRequest request) {
        HttpServletRequest original = unwrap(request);
        Enumeration<String> headers = original.getHeaders(X_FORWARDED_FOR);
        List<String> headerLines = headers == null ? List.of() : Collections.list(headers);
        for (int line = headerLines.size() - 1; line >= 0; line--) {
            String[] entries = headerLines.get(line).split(",");
            for (int i = entries.length - 1; i >= 0; i--) {
                String entry = entries[i].trim();
                if (!entry.isEmpty()) {
                    return entry;
                }
            }
        }
        return original.getRemoteAddr();
    }

    private static HttpServletRequest unwrap(HttpServletRequest request) {
        ServletRequest current = request;
        while (current instanceof ServletRequestWrapper wrapper
                && wrapper.getRequest() instanceof HttpServletRequest) {
            current = wrapper.getRequest();
        }
        return (HttpServletRequest) current;
    }

    boolean tryAcquire(String key) {
        return tryAcquire(key, MAX_REQUESTS);
    }

    private boolean tryAcquire(String key, int maxRequests) {
        long now = clock.millis();
        if (windows.size() > CLEANUP_THRESHOLD) {
            windows.values().removeIf(window -> window.isExpired(now));
        }
        Window window = windows.compute(key, (k, current) ->
                current == null || current.isExpired(now) ? new Window(now, 1) : current.increment());
        return window.count() <= maxRequests;
    }

    private record Window(long startMillis, int count) {
        boolean isExpired(long now) {
            return now - startMillis >= WINDOW.toMillis();
        }

        Window increment() {
            return new Window(startMillis, count + 1);
        }
    }
}
