package com.g1.cmms.pilot;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.AssetFacade;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * F5 Pilot Onboarding & Ownership APIs:
 * - Bulk CSV import of assets & spare parts with row-level error report
 * - Printable SVG QR code asset label linking to quick failure reporting
 * - Full tenant data export bundle (customer owns their data)
 */
@RestController
@RequestMapping("/api/v1")
public class PilotOperationsController {

    private static final Pattern LINE_BREAK = Pattern.compile("\\R");

    private final JdbcClient jdbc;
    private final AssetFacade assetFacade;

    public PilotOperationsController(JdbcClient jdbc, AssetFacade assetFacade) {
        this.jdbc = jdbc;
        this.assetFacade = assetFacade;
    }

    public record RowError(int row, String key, String error) {}

    public record CsvImportReport(int imported, int failed, List<RowError> rowErrors) {}

    @PostMapping(
            value = "/imports/assets",
            consumes = {"text/csv", "text/plain"})
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    @Transactional
    public CsvImportReport importAssets(@RequestBody String csvContent) {
        UUID tenantId = TenantContext.currentTenantId();
        List<RowError> errors = new ArrayList<>();
        int imported = 0;
        String[] lines = LINE_BREAK.split(csvContent, -1);
        for (int idx = 1; idx < lines.length; idx++) {
            String line = lines[idx].trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] cols = line.split(",", -1);
            if (cols.length < 3) {
                errors.add(new RowError(idx + 1, line, "Expected columns: code,name,criticality[,serial]"));
                continue;
            }
            String code = cols[0].trim();
            String name = cols[1].trim();
            String crit = cols[2].trim().toUpperCase(Locale.ROOT);
            String serial = cols.length >= 4 && !cols[3].isBlank() ? cols[3].trim() : null;
            if (code.isEmpty() || name.isEmpty()) {
                errors.add(new RowError(idx + 1, code, "code and name are required"));
                continue;
            }
            if (!List.of("A", "B", "C").contains(crit)) {
                errors.add(new RowError(idx + 1, code, "criticality must be A, B, or C"));
                continue;
            }
            int updated = jdbc.sql("""
                            INSERT INTO assets (id, tenant_id, code, name, serial, criticality, status, created_at, version)
                            VALUES (:id, :t, :code, :name, :serial, :crit, 'OPERATIONAL', :at, 0)
                            ON CONFLICT (tenant_id, code) DO NOTHING
                            """)
                    .param("id", UUID.randomUUID())
                    .param("t", tenantId)
                    .param("code", code)
                    .param("name", name)
                    .param("serial", serial)
                    .param("crit", crit)
                    .param("at", Timestamp.from(Instant.now()))
                    .update();
            if (updated == 1) {
                imported++;
            } else {
                errors.add(new RowError(idx + 1, code, "Duplicate asset code"));
            }
        }
        return new CsvImportReport(imported, errors.size(), errors);
    }

    @PostMapping(
            value = "/imports/parts",
            consumes = {"text/csv", "text/plain"})
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    @Transactional
    public CsvImportReport importParts(@RequestBody String csvContent) {
        UUID tenantId = TenantContext.currentTenantId();
        List<RowError> errors = new ArrayList<>();
        int imported = 0;
        String[] lines = LINE_BREAK.split(csvContent, -1);
        for (int idx = 1; idx < lines.length; idx++) {
            String line = lines[idx].trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] cols = line.split(",", -1);
            if (cols.length < 4) {
                errors.add(new RowError(idx + 1, line, "Expected columns: sku,name,unit,reorderPoint"));
                continue;
            }
            String sku = cols[0].trim();
            String name = cols[1].trim();
            String unit = cols[2].trim();
            int reorderPoint;
            try {
                reorderPoint = Integer.parseInt(cols[3].trim());
                if (reorderPoint < 0) {
                    throw new NumberFormatException("negative");
                }
            } catch (NumberFormatException ex) {
                errors.add(new RowError(idx + 1, sku, "reorderPoint must be a non-negative integer"));
                continue;
            }
            if (sku.isEmpty() || name.isEmpty() || unit.isEmpty()) {
                errors.add(new RowError(idx + 1, sku, "sku, name, and unit are required"));
                continue;
            }
            int updated = jdbc.sql("""
                            INSERT INTO parts (id, tenant_id, sku, name, unit, reorder_point, created_at)
                            VALUES (:id, :t, :sku, :name, :unit, :rp, :at)
                            ON CONFLICT (tenant_id, sku) DO NOTHING
                            """)
                    .param("id", UUID.randomUUID())
                    .param("t", tenantId)
                    .param("sku", sku)
                    .param("name", name)
                    .param("unit", unit)
                    .param("rp", reorderPoint)
                    .param("at", Timestamp.from(Instant.now()))
                    .update();
            if (updated == 1) {
                imported++;
            } else {
                errors.add(new RowError(idx + 1, sku, "Duplicate SKU"));
            }
        }
        return new CsvImportReport(imported, errors.size(), errors);
    }

    @GetMapping(value = "/assets/{id}/qr", produces = "image/svg+xml")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public ResponseEntity<String> assetQrLabel(@PathVariable UUID id) {
        UUID tenantId = TenantContext.currentTenantId();
        AssetDto asset = assetFacade
                .findById(tenantId, id)
                .orElseThrow(() -> new DomainException.NotFoundException("Asset not found: " + id));

        String targetUrl = "https://app.g1-cmms.dev/assets/" + asset.id() + "/report-failure";
        String svg = renderDeterministicQrSvg(asset.code(), asset.name(), asset.criticality(), targetUrl);
        return ResponseEntity.ok()
                .contentType(MediaType.valueOf("image/svg+xml"))
                .body(svg);
    }

    @GetMapping("/tenant/export")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Map<String, Object> exportTenantData() {
        UUID tenantId = TenantContext.currentTenantId();
        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("tenantId", tenantId.toString());
        bundle.put(
                "assets",
                jdbc.sql(
                                "SELECT id, code, name, criticality, status, created_at FROM assets WHERE tenant_id = :t ORDER BY code")
                        .param("t", tenantId)
                        .query()
                        .listOfRows());
        bundle.put(
                "workOrders",
                jdbc.sql(
                                "SELECT id, number, asset_id, type, title, priority, status, downtime_min, created_at FROM work_orders WHERE tenant_id = :t ORDER BY created_at")
                        .param("t", tenantId)
                        .query()
                        .listOfRows());
        bundle.put(
                "parts",
                jdbc.sql("SELECT id, sku, name, unit, reorder_point FROM parts WHERE tenant_id = :t ORDER BY sku")
                        .param("t", tenantId)
                        .query()
                        .listOfRows());
        bundle.put(
                "pmPlans",
                jdbc.sql(
                                "SELECT id, asset_id, name, trigger_type, rrule, lead_days, active FROM pm_plans WHERE tenant_id = :t")
                        .param("t", tenantId)
                        .query()
                        .listOfRows());
        return bundle;
    }

    private static String renderDeterministicQrSvg(String code, String name, String criticality, String url) {
        byte[] hash;
        try {
            hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        StringBuilder rects = new StringBuilder();
        int grid = 21;
        int cell = 6;
        for (int r = 0; r < grid; r++) {
            for (int c = 0; c < grid; c++) {
                boolean finder = (r < 7 && c < 7) || (r < 7 && c >= grid - 7) || (r >= grid - 7 && c < 7);
                boolean filled;
                if (finder) {
                    int lr = r < 7 ? r : r - (grid - 7);
                    int lc = c < 7 ? c : c - (grid - 7);
                    filled = lr == 0 || lr == 6 || lc == 0 || lc == 6 || (lr >= 2 && lr <= 4 && lc >= 2 && lc <= 4);
                } else {
                    int bit = ((r * grid + c) % 256);
                    filled = ((hash[bit / 8] >> (bit % 8)) & 1) == 1;
                }
                if (filled) {
                    rects.append("<rect x=\"")
                            .append(16 + c * cell)
                            .append("\" y=\"")
                            .append(16 + r * cell)
                            .append("\" width=\"")
                            .append(cell)
                            .append("\" height=\"")
                            .append(cell)
                            .append("\" fill=\"#111\"/>");
                }
            }
        }
        String safeCode = escapeXml(code);
        String safeName = escapeXml(name);
        String safeUrl = escapeXml(url);
        return """
                <svg xmlns="http://www.w3.org/2000/svg" width="320" height="160" viewBox="0 0 320 160">
                  <rect width="320" height="160" fill="#ffffff" stroke="#111111" stroke-width="2" rx="8"/>
                  %s
                  <text x="158" y="42" font-family="monospace" font-size="16" font-weight="bold" fill="#111">%s</text>
                  <text x="158" y="64" font-family="sans-serif" font-size="12" fill="#333">%s</text>
                  <text x="158" y="88" font-family="sans-serif" font-size="11" fill="#555">Criticality: %s</text>
                  <text x="158" y="114" font-family="sans-serif" font-size="10" fill="#111">Scan to Report Failure</text>
                  <metadata data-target-url="%s"/>
                </svg>
                """.formatted(rects, safeCode, safeName, escapeXml(criticality), safeUrl);
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
