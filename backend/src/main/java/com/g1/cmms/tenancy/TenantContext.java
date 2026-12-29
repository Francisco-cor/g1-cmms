package com.g1.cmms.tenancy;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

public final class TenantContext {

    public static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final String DEFAULT_ACTOR = "system";

    private static final ThreadLocal<@Nullable UUID> CURRENT_TENANT = new ThreadLocal<>();
    private static final ThreadLocal<@Nullable String> CURRENT_ACTOR = new ThreadLocal<>();
    private static final ThreadLocal<@Nullable Role> CURRENT_ROLE = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(UUID tenantId, String actor) {
        set(tenantId, actor, Role.ADMIN);
    }

    public static void set(UUID tenantId, String actor, Role role) {
        CURRENT_TENANT.set(tenantId);
        CURRENT_ACTOR.set(actor);
        CURRENT_ROLE.set(role);
    }

    public static void clear() {
        CURRENT_TENANT.remove();
        CURRENT_ACTOR.remove();
        CURRENT_ROLE.remove();
    }

    public static UUID currentTenantId() {
        UUID id = CURRENT_TENANT.get();
        if (id == null) {
            throw new IllegalStateException("TenantContext is not set for current execution thread");
        }
        return id;
    }

    public static @Nullable UUID currentTenantIdOrNull() {
        return CURRENT_TENANT.get();
    }

    public static String currentActor() {
        String actor = CURRENT_ACTOR.get();
        return actor != null ? actor : DEFAULT_ACTOR;
    }

    public static Role currentRole() {
        Role role = CURRENT_ROLE.get();
        return role != null ? role : Role.VIEWER;
    }
}
