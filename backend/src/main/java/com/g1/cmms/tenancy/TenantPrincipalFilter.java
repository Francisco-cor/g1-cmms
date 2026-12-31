package com.g1.cmms.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Extracts tenant_id and role strictly from the authenticated principal (ADR-010).
 * Never reads tenant identity from request headers, query params, or JSON bodies.
 */
@Component
public class TenantPrincipalFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                G1Principal principal = extractPrincipal(auth);
                if (principal != null) {
                    TenantContext.set(principal.tenantId(), principal.subject(), principal.role());
                    MDC.put("tenantId", principal.tenantId().toString());
                    MDC.put("actor", principal.subject());
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            MDC.remove("tenantId");
            MDC.remove("actor");
        }
    }

    public static @Nullable G1Principal extractPrincipal(Authentication auth) {
        Object p = auth.getPrincipal();
        if (p instanceof G1Principal g1) {
            return g1;
        }
        if (p instanceof OidcUser oidc) {
            UUID tid = KeycloakAuthoritiesExtractor.extractTenantIdFromClaims(oidc.getClaims());
            String sub = oidc.getSubject();
            if (tid == null || sub == null || sub.isBlank()) {
                return null;
            }
            Set<GrantedAuthority> merged = new LinkedHashSet<>(auth.getAuthorities());
            merged.addAll(KeycloakAuthoritiesExtractor.extractRolesFromClaims(oidc.getClaims()));
            Role role = resolveRole(merged);
            return new G1Principal(sub, tid, role, Set.of());
        }
        if (p instanceof Jwt jwt) {
            UUID tid = KeycloakAuthoritiesExtractor.extractTenantIdFromClaims(jwt.getClaims());
            String sub = jwt.getSubject();
            if (tid == null || sub == null || sub.isBlank()) {
                return null;
            }
            String scopeStr = jwt.getClaimAsString("scope");
            Set<String> scopes = scopeStr == null || scopeStr.isBlank() ? Set.of() : Set.of(scopeStr.split(" ", -1));
            Set<GrantedAuthority> merged = new LinkedHashSet<>(auth.getAuthorities());
            merged.addAll(KeycloakAuthoritiesExtractor.extractRolesFromClaims(jwt.getClaims()));
            Role role = scopes.contains("suggestions:write") ? Role.SERVICE_G2 : resolveRole(merged);
            return new G1Principal(sub, tid, role, scopes);
        }
        return null;
    }

    private static Role resolveRole(Collection<? extends GrantedAuthority> authorities) {
        Set<String> names = authorities.stream()
                .map(GrantedAuthority::getAuthority)
                .map(a -> a.toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
        for (Role r : Role.values()) {
            if (names.contains("ROLE_" + r.name())) {
                return r;
            }
        }
        return Role.VIEWER;
    }
}
