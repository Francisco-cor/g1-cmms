package com.g1.cmms.reporting.internal;

import com.g1.cmms.reporting.KpiReportDto;
import com.g1.cmms.tenancy.TenantContext;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportingController {

    private final ReportingService reportingService;

    public ReportingController(ReportingService reportingService) {
        this.reportingService = reportingService;
    }

    @GetMapping("/kpis")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public KpiReportDto kpis(
            @RequestParam(required = false) @Nullable Instant from,
            @RequestParam(required = false) @Nullable Instant to) {
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(30, ChronoUnit.DAYS);
        return reportingService.computeKpis(TenantContext.currentTenantId(), effectiveFrom, effectiveTo);
    }
}
