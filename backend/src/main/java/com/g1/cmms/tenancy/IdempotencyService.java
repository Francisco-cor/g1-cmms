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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotency-Key store (F4) supporting safe retries for POST /work-orders, transitions, and offline PWA sync (F5).
 */
@Service
public class IdempotencyService {

    private final JdbcClient jdbc;

    public IdempotencyService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record CachedResponse(int status, String body, String requestHash) {}

    public static final class IdempotencyConflictException extends DomainException {
        public IdempotencyConflictException(String message) {
            super(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency Key Conflict", "idempotency-conflict", message);
        }
    }

    @Transactional(readOnly = true)
    public Optional<CachedResponse> findValid(UUID tenantId, String key, String requestHash) {
        Optional<CachedResponse> existing = jdbc.sql("""
                        SELECT response_status, response_body, request_hash
                        FROM idempotency_keys
                        WHERE tenant_id = :tenantId AND key = :key AND expires_at > now()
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
                        INSERT INTO idempotency_keys (tenant_id, key, request_hash, response_status, response_body, created_at, expires_at)
                        VALUES (:tenantId, :key, :hash, :status, :body, :createdAt, :expiresAt)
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
}
