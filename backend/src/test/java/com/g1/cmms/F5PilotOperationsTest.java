package com.g1.cmms;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class F5PilotOperationsTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    AssetService assetService;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void bulkCsvImportReportsRowErrorsAndGeneratesQrAndScopedExport() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var adminB = TestAuth.as(TENANT_B, "admin-b", Role.ADMIN);

        String assetsCsv = """
                code,name,criticality,serial
                CSV-01,CNC Mill 1,A,SN-1001
                CSV-BAD,Invalid Crit,Z,SN-1002
                CSV-02,Lathe 2,B,SN-1003
                CSV-01,Duplicate Code,A,SN-1004
                """;
        mvc.perform(post("/api/v1/imports/assets")
                        .with(adminA)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content(assetsCsv))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(2))
                .andExpect(jsonPath("$.failed").value(2))
                .andExpect(jsonPath("$.rowErrors.length()").value(2));

        String partsCsv = """
                sku,name,unit,reorderPoint
                P-100,V-Belt,EA,4
                P-BAD,Bad Qty,EA,-1
                """;
        mvc.perform(post("/api/v1/imports/parts")
                        .with(adminA)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content(partsCsv))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.failed").value(1));

        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        AssetDto assetA =
                assetService.listAssets(TENANT_A, null, null, null, 10).items().getFirst();
        TenantContext.clear();

        // QR SVG label contains asset code and report-failure deep link
        mvc.perform(get("/api/v1/assets/{id}/qr", assetA.id()).with(adminA))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/svg+xml"))
                .andExpect(content().string(containsString("report-failure")))
                .andExpect(content().string(containsString(assetA.code())));

        // Tenant B gets 404 on Tenant A QR label
        mvc.perform(get("/api/v1/assets/{id}/qr", assetA.id()).with(adminB)).andExpect(status().isNotFound());

        // Full tenant export returns Tenant A's 2 assets and 1 part, and 0 for Tenant B
        mvc.perform(get("/api/v1/tenant/export").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(2))
                .andExpect(jsonPath("$.parts.length()").value(1));

        mvc.perform(get("/api/v1/tenant/export").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(0));
    }
}
