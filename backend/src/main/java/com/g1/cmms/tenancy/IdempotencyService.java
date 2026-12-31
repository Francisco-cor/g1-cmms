package com.g1.cmms.tenancy;

import com.g1.cmms.shared.DomainException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Atomic Idempotency-Key store (F4/N1) supporting safe retries for POST /work-orders,
 * transitions, meter readings, and offline PWA sync without TOCTOU race duplicates.
 */
@Service
public class IdempotencyService {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public IdempotencyService(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public record CachedResponse(int status, String body, String requestHash) {}

    public static final class IdempotencyConflictException extends DomainException {
        public IdempotencyConflictException(String message) {
            super(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency Key Conflict", "idempotency-conflict", message);
        }
    }

    /**
     * Atomically claims (tenantId, key) inside a single transaction before executing the domain mutation.
     * Concurrent identical retries block on the claimed row until the winner commits, then replay the exact cached response.
     */
    @Transactional
    public <T> T executeIdempotent(
            UUID tenantId, String key, String requestHash, int successStatus, Supplier<T> action, Class<T> type) {
        Instant now = Instant.now();
        jdbc.sql("""
                        DELETE FROM idempotency_keys
                        WHERE tenant_id = :tenantId AND key = :key AND expires_at <= :now
                        """)
                .param("tenantId", tenantId)
                .param("key", key)
                .param("now", Timestamp.from(now))
                .update();

        int claimed = jdbc.sql("""
                        INSERT INTO idempotency_keys (
                            tenant_id, key, request_hash, response_status, response_body, state, created_at, expires_at
                        )
                        VALUES (:tenantId, :key, :hash, 0, '', 'IN_PROGRESS', :createdAt, :expiresAt)
                        ON CONFLICT (tenant_id, key) DO NOTHING
                        """)
                .param("tenantId", tenantId)
                .param("key", key)
                .param("hash", requestHash)
                .param("createdAt", Timestamp.from(now))
                .param("expiresAt", Timestamp.from(now.plus(24, ChronoUnit.HOURS)))
                .update();

        if (claimed == 0) {
            StoredRow existing = jdbc.sql("""
                            SELECT request_hash, response_status, response_body, state
                            FROM idempotency_keys
                            WHERE tenant_id = :tenantId AND key = :key
                            FOR UPDATE
                            """)
                    .param("tenantId", tenantId)
                    .param("key", key)
                    .query((rs, i) -> new StoredRow(
                            rs.getString("request_hash"),
                            rs.getInt("response_status"),
                            rs.getString("response_body"),
                            rs.getString("state")))
                    .optional()
                    .orElseThrow(() -> new DomainException.ConflictException(
                            "Idempotency key state changed concurrently for key '" + key + "'"));

            if (!existing.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key '" + key + "' was already used with a different request payload");
            }
            if (!"COMPLETED".equals(existing.state())) {
                throw new DomainException.ConflictException(
                        "Request with Idempotency-Key '" + key + "' is still in progress");
            }
            return objectMapper.readValue(existing.responseBody(), type);
        }

        T result = action.get();
        String serialized = objectMapper.writeValueAsString(result);
        jdbc.sql("""
                        UPDATE idempotency_keys
                        SET state = 'COMPLETED', response_status = :status, response_body = :body
                        WHERE tenant_id = :tenantId AND key = :key
                        """)
                .param("status", successStatus)
                .param("body", serialized)
                .param("tenantId", tenantId)
                .param("key", key)
                .update();
        return result;
    }

    @Transactional(readOnly = true)
    public Optional<CachedResponse> findValid(UUID tenantId, String key, String requestHash) {
        Optional<CachedResponse> existing = jdbc.sql("""
                        SELECT response_status, response_body, request_hash
                        FROM idempotency_keys
                        WHERE tenant_id = :tenantId AND key = :key AND state = 'COMPLETED' AND expires_at > now()
                        """)
                .param("tenantId", tenantId)
                .param("key", key)
                .query((rs, i) -> new CachedResponse(
                        rs.getInt("response_status"), rs.getString("response_body"), rs.getString("request_hash")))
                .optional();

        if (existing.isPresent() && !existing.get().requestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key '" + key + "' was already used with a different request payload");
        }
        return existing;
    }

    @Transactional
    public void store(UUID tenantId, String key, String requestHash, int status, String responseBody) {
        Instant now = Instant.now();
        jdbc.sql("""
                        INSERT INTO idempotency_keys (
                            tenant_id, key, request_hash, response_status, response_body, state, created_at, expires_at
                        )
                        VALUES (:tenantId, :key, :hash, :status, :body, 'COMPLETED', :createdAt, :expiresAt)
                        ON CONFLICT (tenant_id, key) DO NOTHING
                        """)
                .param("tenantId", tenantId)
                .param("key", key)
                .param("hash", requestHash)
                .param("status", status)
                .param("body", responseBody)
                .param("createdAt", Timestamp.from(now))
                .param("expiresAt", Timestamp.from(now.plus(24, ChronoUnit.HOURS)))
                .update();
    }

    public static String sha256(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record StoredRow(String requestHash, int responseStatus, String responseBody, String state) {}
}
