package com.g1.cmms.tenancy;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/**
 * Maps Keycloak 26 OIDC / JWT claims (realm_access.roles, resource_access.*.roles,
 * and Organizations tenant_id attributes) into Spring Security GrantedAuthorities and G1 tenant identity.
 */
public final class KeycloakAuthoritiesExtractor {

    private KeycloakAuthoritiesExtractor() {}

    public static Set<GrantedAuthority> extractRolesFromClaims(Map<String, Object> claims) {
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();

        Object realmAccess = claims.get("realm_access");
        if (realmAccess instanceof Map<?, ?> realmMap) {
            addRolesFromObject(realmMap.get("roles"), authorities);
        }

        Object resourceAccess = claims.get("resource_access");
        if (resourceAccess instanceof Map<?, ?> resourceMap) {
            Object bffClient = resourceMap.get("g1-bff");
            if (bffClient instanceof Map<?, ?> clientMap) {
                addRolesFromObject(clientMap.get("roles"), authorities);
            }
        }

        // Also support flat "roles" claim when configured via custom Keycloak protocol mapper
        addRolesFromObject(claims.get("roles"), authorities);

        Object scopeObj = claims.get("scope");
        if (scopeObj instanceof String scopeStr && !scopeStr.isBlank()) {
            for (String s : scopeStr.split(" ", -1)) {
                if ("suggestions:write".equals(s)) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + Role.SERVICE_G2.name()));
                }
            }
        }

        return authorities;
    }

    /**
     * Extracts tenant_id strictly from verified token claims (ADR-010):
     * 1. Top-level "tenant_id" claim (from Keycloak protocol mapper)
     * 2. Keycloak 26 Organizations "organization" claim attribute ("tenant_id")
     * Returns null if missing or malformed — never falls back to a default tenant.
     */
    public static @Nullable UUID extractTenantIdFromClaims(Map<String, Object> claims) {
        Object direct = claims.get("tenant_id");
        UUID directUuid = parseUuidOrNull(direct);
        if (directUuid != null) {
            return directUuid;
        }

        Object orgObj = claims.get("organization");
        if (orgObj instanceof Map<?, ?> orgMap) {
            for (Object entry : orgMap.values()) {
                if (entry instanceof Map<?, ?> orgAttrs) {
                    UUID fromAttr = parseUuidOrNull(orgAttrs.get("tenant_id"));
                    if (fromAttr != null) {
                        return fromAttr;
                    }
                }
            }
        }
        return null;
    }

    public static OAuth2UserService<OidcUserRequest, OidcUser> oidcUserService() {
        OidcUserService delegate = new OidcUserService();
        return userRequest -> {
            OidcUser oidcUser = delegate.loadUser(userRequest);
            Set<GrantedAuthority> mapped = new LinkedHashSet<>(oidcUser.getAuthorities());
            mapped.addAll(extractRolesFromClaims(oidcUser.getClaims()));
            return new DefaultOidcUser(mapped, oidcUser.getIdToken(), oidcUser.getUserInfo());
        };
    }

    public static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter defaultConverter = new JwtGrantedAuthoritiesConverter();
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter((Jwt jwt) -> {
            Set<GrantedAuthority> authorities = new LinkedHashSet<>();
            Collection<GrantedAuthority> base = defaultConverter.convert(jwt);
            if (base != null) {
                authorities.addAll(base);
            }
            authorities.addAll(extractRolesFromClaims(jwt.getClaims()));
            return authorities;
        });
        return converter;
    }

    private static void addRolesFromObject(@Nullable Object rolesObj, Set<GrantedAuthority> out) {
        if (rolesObj instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof String roleName && !roleName.isBlank()) {
                    String normalized = roleName.trim().toUpperCase(Locale.ROOT);
                    String prefixed = normalized.startsWith("ROLE_") ? normalized : "ROLE_" + normalized;
                    out.add(new SimpleGrantedAuthority(prefixed));
                }
            }
        }
    }

    private static @Nullable UUID parseUuidOrNull(@Nullable Object raw) {
        String candidate = null;
        if (raw instanceof String s && !s.isBlank()) {
            candidate = s.trim();
        } else if (raw instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof String s) {
            candidate = s.trim();
        }
        if (candidate == null || candidate.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(candidate);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
