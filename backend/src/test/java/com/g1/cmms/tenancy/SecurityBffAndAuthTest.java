package com.g1.cmms.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.TestAuth;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

/**
 * E1 Security & BFF Verification:
 * - CSRF protection rejects mutating requests without token (403 RFC 9457)
 * - Keycloak OidcUser & G2 service-account Jwt principal extraction
 * - /api/v1/auth/me exposes identity without leaking tokens
 * - Client-supplied X-Tenant-Id / JSON tenantId spoofing is ignored (ADR-010)
 * - TenantJobRunner iterates all tenants cleanly with isolated contexts
 */
@SpringBootTest
@AutoConfigureMockMvc
class SecurityBffAndAuthTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    TenantJobRunner jobRunner;

    @Autowired
    AuditService auditService;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void mutatingRequestWithoutCsrfTokenReturns403ProblemDetails() throws Exception {
        G1Principal principal = new G1Principal("admin-a", TENANT_A, Role.ADMIN, Set.of());
        var auth = new UsernamePasswordAuthenticationToken(
                principal, "N/A", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        // Without CSRF -> 403 Forbidden
        mvc.perform(post("/api/v1/assets")
                        .with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"NO-CSRF","name":"Should Fail","criticality":"A"}"""))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.title").value("Forbidden"));

        // With CSRF -> 201 Created
        mvc.perform(post("/api/v1/assets")
                        .with(authentication(auth))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"WITH-CSRF","name":"Should Succeed","criticality":"A"}"""))
                .andExpect(status().isCreated());
    }

    @Test
    void oidcUserAndG2ServiceJwtExtractionAndAuthMeWithoutTokens() throws Exception {
        // 1. Keycloak OidcUser (Organizations tenant_id claim)
        OidcIdToken idToken = new OidcIdToken(
                "secret-token-never-exposed",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("sub", "kc-planner-1", "tenant_id", TENANT_A.toString()));
        var oidcUser = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_PLANNER")), idToken);
        var oidcAuth = new UsernamePasswordAuthenticationToken(oidcUser, "N/A", oidcUser.getAuthorities());

        mvc.perform(get("/api/v1/auth/me").with(authentication(oidcAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.subject").value("kc-planner-1"))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.role").value("PLANNER"))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.accessToken").doesNotExist());

        // 2. G2 Service Account Jwt with suggestions:write scope
        Jwt jwt = new Jwt(
                "jwt-value",
                Instant.now(),
                Instant.now().plusSeconds(600),
                Map.of("alg", "RS256"),
                Map.of(
                        "sub", "g2-service-account",
                        "tenant_id", TENANT_B.toString(),
                        "scope", "profile suggestions:write"));
        var jwtAuth = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_SERVICE_G2")));
        G1Principal extracted = TenantPrincipalFilter.extractPrincipal(jwtAuth);
        assertThat(extracted).isNotNull();
        assertThat(extracted.role()).isEqualTo(Role.SERVICE_G2);
        assertThat(extracted.tenantId()).isEqualTo(TENANT_B);
        assertThat(extracted.hasScope("suggestions:write")).isTrue();
        assertThat(extracted.getName()).isEqualTo("g2-service-account");

        // 3. Missing tenant_id claim returns null principal (never falls back to default tenant!)
        Jwt badJwt = new Jwt(
                "jwt-no-tenant",
                Instant.now(),
                Instant.now().plusSeconds(600),
                Map.of("alg", "RS256"),
                Map.of("sub", "orphan-user"));
        assertThat(TenantPrincipalFilter.extractPrincipal(new JwtAuthenticationToken(badJwt)))
                .isNull();
    }

    @Test
    void tenantSpoofingHeadersAndJsonFieldsAreCompletelyIgnored() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);

        // Attempt to spoof TENANT_B via header and extra JSON field
        mvc.perform(post("/api/v1/assets")
                        .with(adminA)
                        .header("X-Tenant-Id", TENANT_B.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"%s","code":"SPOOF-01","name":"Press A","criticality":"A"}""".formatted(TENANT_B)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()));

        // Tenant B still sees 0 assets
        mvc.perform(get("/api/v1/assets").with(TestAuth.as(TENANT_B, "admin-b", Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void tenantJobRunnerIteratesAllTenantsAndAuditServicePersistsDiff() throws Exception {
        List<UUID> visited = new ArrayList<>();
        jobRunner.runForEachTenant("nightly-job", tid -> {
            assertThat(TenantContext.currentTenantId()).isEqualTo(tid);
            visited.add(tid);
            auditService.record(tid, "nightly-job", "HEARTBEAT", "tenant", tid.toString(), Map.of("ok", true));
        });
        assertThat(visited).contains(TENANT_A, TENANT_B);
        assertThat(TenantContext.currentTenantIdOrNull()).isNull();
    }

    @Test
    void benchAuthFilterRefusesToStartWhenOidcIsEnabled() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new BenchAuthFilter(true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OIDC");
        org.assertj.core.api.Assertions.assertThatCode(() -> new BenchAuthFilter(false))
                .doesNotThrowAnyException();
    }

    @Test
    void keycloakRealmRolesAndOrganizationsClaimsExtractWithoutSyntheticAuthorities() {
        // 1. OidcUser with Keycloak realm_access.roles + Organizations tenant_id attribute (no ROLE_* in authorities)
        OidcIdToken idToken = new OidcIdToken(
                "kc-id-token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of(
                        "sub",
                        "kc-org-admin",
                        "realm_access",
                        Map.of("roles", List.of("ADMIN")),
                        "organization",
                        Map.of("plant-alpha", Map.of("tenant_id", List.of(TENANT_A.toString())))));
        var oidcUser = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), idToken);
        var oidcAuth = new UsernamePasswordAuthenticationToken(oidcUser, "N/A", oidcUser.getAuthorities());

        G1Principal extractedOidc = TenantPrincipalFilter.extractPrincipal(oidcAuth);
        assertThat(extractedOidc).isNotNull();
        assertThat(extractedOidc.tenantId()).isEqualTo(TENANT_A);
        assertThat(extractedOidc.role()).isEqualTo(Role.ADMIN);

        // 2. JwtAuthenticationConverter maps realm_access.roles -> ROLE_PLANNER
        Jwt jwt = new Jwt(
                "kc-jwt",
                Instant.now(),
                Instant.now().plusSeconds(600),
                Map.of("alg", "RS256"),
                Map.of(
                        "sub",
                        "kc-jwt-planner",
                        "tenant_id",
                        TENANT_B.toString(),
                        "realm_access",
                        Map.of("roles", List.of("planner"))));
        var converted =
                KeycloakAuthoritiesExtractor.jwtAuthenticationConverter().convert(jwt);
        assertThat(converted).isNotNull();
        assertThat(converted.getAuthorities()).extracting("authority").contains("ROLE_PLANNER");
        G1Principal extractedJwt = TenantPrincipalFilter.extractPrincipal(converted);
        assertThat(extractedJwt).isNotNull();
        assertThat(extractedJwt.tenantId()).isEqualTo(TENANT_B);
        assertThat(extractedJwt.role()).isEqualTo(Role.PLANNER);
    }

    @Test
    void actuatorPrometheusRequiresAdminRoleWhileHealthRemainsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").with(TestAuth.as(TENANT_A, "viewer-a", Role.VIEWER)))
                .andExpect(status().isForbidden());
    }
}
