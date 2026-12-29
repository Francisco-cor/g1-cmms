package com.g1.cmms.tenancy;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/** Per-tenant token bucket rate limiter returning 429 Too Many Requests with Retry-After (F4). */
@Component
public class TenantRateLimitFilter extends OncePerRequestFilter {

    private final ConcurrentHashMap<UUID, Bucket> buckets = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;
    private volatile long capacityPerMinute;

    public TenantRateLimitFilter(
            ObjectMapper objectMapper, @Value("${g1.ratelimit.requests-per-minute:600}") long capacityPerMinute) {
        this.objectMapper = objectMapper;
        this.capacityPerMinute = capacityPerMinute;
    }

    public void resetForTenant(UUID tenantId, long customCapacity) {
        buckets.put(tenantId, newBucket(customCapacity));
    }

    public void clearAll() {
        buckets.clear();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        UUID tenantId = TenantContext.currentTenantIdOrNull();
        if (tenantId == null || !request.getRequestURI().startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }
        Bucket bucket = buckets.computeIfAbsent(tenantId, k -> newBucket(capacityPerMinute));
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            response.setHeader("X-Rate-Limit-Remaining", String.valueOf(probe.getRemainingTokens()));
            filterChain.doFilter(request, response);
        } else {
            long waitSeconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(waitSeconds));
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                    HttpStatus.TOO_MANY_REQUESTS, "Tenant API rate limit exceeded. Retry after " + waitSeconds + "s.");
            pd.setTitle("Too Many Requests");
            pd.setType(URI.create("https://g1-cmms.dev/problems/rate-limit-exceeded"));
            pd.setProperty("timestamp", Instant.now().toString());
            response.getWriter().write(objectMapper.writeValueAsString(pd));
        }
    }

    private static Bucket newBucket(long capacity) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(capacity)
                .refillGreedy(capacity, Duration.ofMinutes(1))
                .build();
        return Bucket.builder().addLimit(limit).build();
    }
}
