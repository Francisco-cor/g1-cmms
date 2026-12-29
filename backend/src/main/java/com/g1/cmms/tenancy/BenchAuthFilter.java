package com.g1.cmms.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Local-only benchmark authentication filter (E3).
 * Active ONLY when SPRING_PROFILES_ACTIVE=bench and explicitly refuses to start if OIDC is enabled.
 */
@Component
@Profile("bench")
public class BenchAuthFilter extends OncePerRequestFilter {

    public static final UUID BENCH_DEMO_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000099");
    private static final String BENCH_TOKEN = "Bearer bench-demo-admin";

    public BenchAuthFilter(@Value("${g1.security.oidc-enabled:false}") boolean oidcEnabled) {
        if (oidcEnabled) {
            throw new IllegalStateException("BenchAuthFilter cannot be enabled when OIDC is active");
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        if (BENCH_TOKEN.equals(authHeader) && SecurityContextHolder.getContext().getAuthentication() == null) {
            G1Principal principal = new G1Principal("bench-user", BENCH_DEMO_TENANT_ID, Role.ADMIN, Set.of());
            var auth = new UsernamePasswordAuthenticationToken(
                    principal, "N/A", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
        filterChain.doFilter(request, response);
    }
}
