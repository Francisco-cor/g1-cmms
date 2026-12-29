package com.g1.cmms.tenancy;

import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            TenantPrincipalFilter tenantPrincipalFilter,
            TenantRateLimitFilter tenantRateLimitFilter,
            ObjectProvider<BenchAuthFilter> benchAuthFilterProvider,
            ObjectMapper objectMapper,
            @Value("${g1.security.oidc-enabled:false}") boolean oidcEnabled,
            @Value("${g1.security.csrf-enabled:true}") boolean csrfEnabled)
            throws Exception {
        http.sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth.requestMatchers(
                                "/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus")
                        .permitAll()
                        .requestMatchers("/api/**")
                        .authenticated()
                        .anyRequest()
                        .permitAll())
                .exceptionHandling(eh -> eh.authenticationEntryPoint((req, res, ex) -> writeProblem(
                                res, objectMapper, HttpStatus.UNAUTHORIZED, "Unauthorized", "Authentication required"))
                        .accessDeniedHandler((req, res, ex) -> writeProblem(
                                res, objectMapper, HttpStatus.FORBIDDEN, "Forbidden", "Insufficient permissions")))
                .addFilterAfter(tenantPrincipalFilter, AnonymousAuthenticationFilter.class)
                .addFilterAfter(tenantRateLimitFilter, TenantPrincipalFilter.class);

        BenchAuthFilter benchFilter = benchAuthFilterProvider.getIfAvailable();
        if (benchFilter != null) {
            http.addFilterBefore(benchFilter, AnonymousAuthenticationFilter.class);
        }

        if (csrfEnabled) {
            http.csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                    .ignoringRequestMatchers("/actuator/**"));
        } else {
            http.csrf(csrf -> csrf.disable());
        }

        if (oidcEnabled) {
            http.oauth2Login(Customizer.withDefaults())
                    .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
        }

        return http.build();
    }

    private static void writeProblem(
            HttpServletResponse res, ObjectMapper mapper, HttpStatus status, String title, String detail)
            throws java.io.IOException {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        pd.setType(URI.create("https://g1-cmms.dev/problems/" + status.value()));
        pd.setProperty("timestamp", Instant.now().toString());
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.getWriter().write(mapper.writeValueAsString(pd));
    }
}
