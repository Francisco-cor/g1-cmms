package com.g1.cmms.tenancy;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

/**
 * F6 Pool / Bridge / Silo DataSource Router:
 * Routes enterprise SILO tenants to their dedicated PostgreSQL database while standard POOL tenants
 * share the pooled RLS-enforced database transparently.
 */
public class TenantRoutingDataSource extends AbstractRoutingDataSource {

    public static final String POOL_KEY = "POOL";

    private final ConcurrentHashMap<UUID, String> tenantToLookupKey = new ConcurrentHashMap<>();
    private final Map<Object, Object> targets = new HashMap<>();

    public TenantRoutingDataSource(DataSource poolDataSource) {
        targets.put(POOL_KEY, poolDataSource);
        setTargetDataSources(new HashMap<>(targets));
        setDefaultTargetDataSource(poolDataSource);
        afterPropertiesSet();
    }

    public synchronized void registerSiloTenant(UUID tenantId, DataSource dedicatedDataSource) {
        String key = "SILO_" + tenantId;
        targets.put(key, dedicatedDataSource);
        tenantToLookupKey.put(tenantId, key);
        setTargetDataSources(new HashMap<>(targets));
        afterPropertiesSet();
    }

    public synchronized void unregisterSiloTenant(UUID tenantId) {
        String key = tenantToLookupKey.remove(tenantId);
        if (key != null) {
            targets.remove(key);
            setTargetDataSources(new HashMap<>(targets));
            afterPropertiesSet();
        }
    }

    public TenancyTier tierFor(UUID tenantId) {
        return tenantToLookupKey.containsKey(tenantId) ? TenancyTier.SILO : TenancyTier.POOL;
    }

    @Override
    protected @Nullable Object determineCurrentLookupKey() {
        UUID tenantId = TenantContext.currentTenantIdOrNull();
        if (tenantId == null) {
            return POOL_KEY;
        }
        return tenantToLookupKey.getOrDefault(tenantId, POOL_KEY);
    }
}
