package com.g1.cmms.tenancy;

import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes non-sensitive BFF session identity to the SPA without ever returning OAuth tokens (ADR-009). */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    @GetMapping("/me")
    public Map<String, Object> me(Authentication authentication) {
        G1Principal principal = TenantPrincipalFilter.extractPrincipal(authentication);
        if (principal == null) {
            return Map.of("authenticated", false);
        }
        return Map.of(
                "authenticated", true,
                "subject", principal.subject(),
                "tenantId", principal.tenantId().toString(),
                "role", principal.role().name());
    }
}
