package com.g1.cmms.metering;

import com.g1.cmms.tenancy.TenantContext;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.Metadata;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.openfeature.sdk.ProviderEvaluation;
import dev.openfeature.sdk.Reason;
import dev.openfeature.sdk.Value;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-tenant Feature Flags via OpenFeature SDK backed by PostgreSQL (tenant_feature_flags with forced RLS).
 * Overrides are strictly scoped per tenant and shared across ECS replicas.
 */
@Service
public class TenantFeatureFlagService {

    private static final Map<String, Boolean> DEFAULT_FLAGS = Map.of(
            "ai_suggestions_enabled", true,
            "offline_pwa_v2", true,
            "silo_routing_enabled", false);

    private final JdbcClient jdbc;
    private final String providerDomain;
    private final Client client;

    public TenantFeatureFlagService(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.providerDomain = "g1-flags-" + UUID.randomUUID();
        OpenFeatureAPI api = OpenFeatureAPI.getInstance();
        api.setProviderAndWait(this.providerDomain, new PostgresTenantFlagProvider(jdbc));
        this.client = api.getClient(this.providerDomain);
    }

    @Transactional(readOnly = true)
    public boolean isEnabled(UUID tenantId, String flagKey, boolean defaultValue) {
        bindTenantIfUnset(tenantId);
        MutableContext ctx = new MutableContext(tenantId.toString());
        ctx.add("tenantId", tenantId.toString());
        return client.getBooleanValue(flagKey, defaultValue, ctx);
    }

    @Transactional
    public void setFlagForTenant(UUID tenantId, String flagKey, boolean enabled) {
        bindTenantIfUnset(tenantId);
        String actor = TenantContext.currentTenantIdOrNull() != null ? TenantContext.currentActor() : "system";
        jdbc.sql("""
                        INSERT INTO tenant_feature_flags (tenant_id, flag_key, enabled, updated_by, updated_at)
                        VALUES (:tenantId, :flagKey, :enabled, :actor, :now)
                        ON CONFLICT (tenant_id, flag_key) DO UPDATE
                        SET enabled = EXCLUDED.enabled,
                            updated_by = EXCLUDED.updated_by,
                            updated_at = EXCLUDED.updated_at
                        """)
                .param("tenantId", tenantId)
                .param("flagKey", flagKey)
                .param("enabled", enabled)
                .param("actor", actor)
                .param("now", Timestamp.from(Instant.now()))
                .update();
    }

    private void bindTenantIfUnset(UUID tenantId) {
        if (TenantContext.currentTenantIdOrNull() == null) {
            jdbc.sql("SELECT set_config('app.tenant_id', :tenantId, true)")
                    .param("tenantId", tenantId.toString())
                    .query(String.class)
                    .single();
        }
    }

    private static final class PostgresTenantFlagProvider implements FeatureProvider {

        private final JdbcClient jdbc;

        private PostgresTenantFlagProvider(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public Metadata getMetadata() {
            return () -> "g1-postgres-tenant-flags";
        }

        @Override
        public ProviderEvaluation<Boolean> getBooleanEvaluation(
                String key, Boolean defaultValue, @Nullable EvaluationContext ctx) {
            String targetingKey = ctx != null ? ctx.getTargetingKey() : null;
            if (targetingKey != null && !targetingKey.isBlank()) {
                UUID tenantId = UUID.fromString(targetingKey);
                Optional<Boolean> override = jdbc.sql("""
                                SELECT enabled
                                FROM tenant_feature_flags
                                WHERE tenant_id = :tenantId AND flag_key = :flagKey
                                """)
                        .param("tenantId", tenantId)
                        .param("flagKey", key)
                        .query(Boolean.class)
                        .optional();
                if (override.isPresent()) {
                    boolean val = override.get();
                    return ProviderEvaluation.<Boolean>builder()
                            .value(val)
                            .variant(val ? "on" : "off")
                            .reason(Reason.TARGETING_MATCH.name())
                            .build();
                }
            }
            boolean resolved = DEFAULT_FLAGS.getOrDefault(key, defaultValue);
            return ProviderEvaluation.<Boolean>builder()
                    .value(resolved)
                    .variant(resolved ? "on" : "off")
                    .reason(Reason.DEFAULT.name())
                    .build();
        }

        @Override
        public ProviderEvaluation<String> getStringEvaluation(
                String key, String defaultValue, @Nullable EvaluationContext ctx) {
            return ProviderEvaluation.<String>builder()
                    .value(defaultValue)
                    .reason(Reason.DEFAULT.name())
                    .build();
        }

        @Override
        public ProviderEvaluation<Integer> getIntegerEvaluation(
                String key, Integer defaultValue, @Nullable EvaluationContext ctx) {
            return ProviderEvaluation.<Integer>builder()
                    .value(defaultValue)
                    .reason(Reason.DEFAULT.name())
                    .build();
        }

        @Override
        public ProviderEvaluation<Double> getDoubleEvaluation(
                String key, Double defaultValue, @Nullable EvaluationContext ctx) {
            return ProviderEvaluation.<Double>builder()
                    .value(defaultValue)
                    .reason(Reason.DEFAULT.name())
                    .build();
        }

        @Override
        public ProviderEvaluation<Value> getObjectEvaluation(
                String key, Value defaultValue, @Nullable EvaluationContext ctx) {
            return ProviderEvaluation.<Value>builder()
                    .value(defaultValue)
                    .reason(Reason.DEFAULT.name())
                    .build();
        }
    }
}
