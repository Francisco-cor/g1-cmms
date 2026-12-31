package com.g1.cmms.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.PostgresTestBase;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Isolated Spring context (never touched by MockMvc's .with(csrf()) post-processor, which replaces
 * CookieCsrfTokenRepository with HttpSessionCsrfTokenRepository in-place) verifying real browser
 * double-submit SPA CSRF cookie -> X-XSRF-TOKEN header flow and security response headers.
 */
@SpringBootTest(properties = "g1.test.spa-csrf-isolated=true")
@AutoConfigureMockMvc
class SpaCsrfDoubleSubmitTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void spaDoubleSubmitCsrfCookieHeaderAndSecurityHeadersWorkEndToEnd() throws Exception {
        G1Principal principal = new G1Principal("admin-spa", TENANT_A, Role.ADMIN, Set.of());
        var auth = new UsernamePasswordAuthenticationToken(
                principal, "N/A", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        // GET emits readable XSRF-TOKEN cookie + security headers
        var getResult = mvc.perform(get("/api/v1/auth/me").with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "frame-ancestors 'none'"))
                .andReturn();
        Cookie xsrfCookie = getResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();

        // POST without X-XSRF-TOKEN header is rejected with 403
        mvc.perform(post("/api/v1/assets")
                        .with(authentication(auth))
                        .cookie(xsrfCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"SPA-CSRF-FAIL","name":"Missing Header","criticality":"A"}"""))
                .andExpect(status().isForbidden());

        // Raw XSRF-TOKEN cookie value sent in X-XSRF-TOKEN header succeeds via SpaCsrfTokenRequestHandler
        mvc.perform(post("/api/v1/assets")
                        .with(authentication(auth))
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"SPA-CSRF-1","name":"SPA Press","criticality":"A"}"""))
                .andExpect(status().isCreated());
    }
}
