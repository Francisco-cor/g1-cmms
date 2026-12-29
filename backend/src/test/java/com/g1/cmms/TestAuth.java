package com.g1.cmms;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.g1.cmms.tenancy.G1Principal;
import com.g1.cmms.tenancy.Role;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

public final class TestAuth {

    private TestAuth() {}

    public static RequestPostProcessor as(UUID tenantId, String subject, Role role) {
        return as(tenantId, subject, role, Set.of());
    }

    public static RequestPostProcessor as(UUID tenantId, String subject, Role role, Set<String> scopes) {
        G1Principal principal = new G1Principal(subject, tenantId, role, scopes);
        var auth = new UsernamePasswordAuthenticationToken(
                principal, "N/A", List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
        return request -> {
            authentication(auth).postProcessRequest(request);
            csrf().postProcessRequest(request);
            return request;
        };
    }
}
