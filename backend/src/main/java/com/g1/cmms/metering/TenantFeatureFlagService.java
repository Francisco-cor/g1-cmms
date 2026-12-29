package com.g1.cmms.metering;

import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.openfeature.sdk.providers.memory.Flag;
import dev.openfeature.sdk.providers.memory.InMemoryProvider;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * F6 Per-Tenant Feature Flags via OpenFeature SDK:
 * Evaluates feature flags using tenantId targeting context without vendor lock-in.
 */
@Service
public class TenantFeatureFlagService {

    private final InMemoryProvider provider;
    private final Client client;

    public TenantFeatureFlagService() {
        Map<String, Flag<?>> flags = new HashMap<>();
        flags.put(
                "ai_suggestions_enabled",
                Flag.<Boolean>builder()
                        .variant("on", true)
                        .variant("off", false)
                        .defaultVariant("on")
                        .build());
        flags.put(
                "offline_pwa_v2",
                Flag.<Boolean>builder()
                        .variant("on", true)
                        .variant("off", false)
                        .defaultVariant("on")
                        .build());
        flags.put(
                "silo_routing_enabled",
                Flag.<Boolean>builder()
                        .variant("on", true)
                        .variant("off", false)
                        .defaultVariant("off")
                        .build());
        this.provider = new InMemoryProvider(flags);
        OpenFeatureAPI api = OpenFeatureAPI.getInstance();
        api.setProviderAndWait("g1-flags", this.provider);
        this.client = api.getClient("g1-flags");
    }

    public boolean isEnabled(UUID tenantId, String flagKey, boolean defaultValue) {
        MutableContext ctx = new MutableContext(tenantId.toString());
        ctx.add("tenantId", tenantId.toString());
        return client.getBooleanValue(flagKey, defaultValue, ctx);
    }

    public void setFlagForTenant(UUID tenantId, String flagKey, boolean enabled) {
        Flag<Boolean> updated = Flag.<Boolean>builder()
                .variant("on", true)
                .variant("off", false)
                .defaultVariant("off")
                .contextEvaluator((flag, ctx) -> tenantId.toString().equals(ctx.getTargetingKey()) ? enabled : false)
                .build();
        provider.updateFlag(flagKey, updated);
    }
}
