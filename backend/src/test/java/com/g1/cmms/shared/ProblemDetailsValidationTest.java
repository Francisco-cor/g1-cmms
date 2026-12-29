package com.g1.cmms.shared;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.TestAuth;
import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * E1 RFC 9457 Problem Details & Validation Coverage:
 * Exercises Bean Validation 400s, Domain BadRequest 400s, malformed ETag 412, and IllegalArgumentException 400s.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProblemDetailsValidationTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    AssetService assetService;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void returnsRfc9457ProblemDetailsForValidationAndMalformedInputs() throws Exception {
        var admin = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);

        // 1. Bean Validation failure (blank code & name) -> 400 Validation Failed with field errors map
        mvc.perform(post("/api/v1/assets")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"","name":""}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors.code").exists())
                .andExpect(jsonPath("$.errors.name").exists());

        // 2. Domain BadRequest: invalid criticality
        mvc.perform(post("/api/v1/assets")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"BAD-CRIT","name":"Press","criticality":"Z"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"));

        // 3. Invalid Base64 cursor -> 400
        mvc.perform(get("/api/v1/assets?cursor=not-a-uuid").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"));

        // 4. Malformed If-Match header -> 412 Precondition Failed
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        AssetDto asset = assetService.createAsset(
                TENANT_A, new AssetService.CreateAssetCommand(null, null, null, "ETAG-1", "Press", null, "A", null));
        TenantContext.clear();

        mvc.perform(patch("/api/v1/assets/{id}", asset.id())
                        .with(admin)
                        .header(HttpHeaders.IF_MATCH, "not-a-number")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated"}"""))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.title").value("Precondition Failed"));

        // 5. Direct GlobalExceptionHandler IllegalArgumentException coverage
        var handler = new GlobalExceptionHandler();
        var pd = handler.handleIllegalArgument(new IllegalArgumentException("bad arg"));
        org.assertj.core.api.Assertions.assertThat(pd.getStatus()).isEqualTo(400);
        org.assertj.core.api.Assertions.assertThat(pd.getDetail()).isEqualTo("bad arg");
    }
}
