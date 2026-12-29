package com.g1.cmms.tenancy;

import java.io.Serializable;
import java.security.Principal;
import java.util.Set;
import java.util.UUID;

/** Authenticated identity derived strictly from OIDC BFF session or verified service JWT (ADR-010). */
public record G1Principal(String subject, UUID tenantId, Role role, Set<String> scopes)
        implements Principal, Serializable {

    @Override
    public String getName() {
        return subject;
    }

    public boolean hasScope(String scope) {
        return scopes.contains(scope);
    }
}
