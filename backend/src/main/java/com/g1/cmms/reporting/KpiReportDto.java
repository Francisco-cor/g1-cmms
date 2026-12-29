package com.g1.cmms.reporting;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record KpiReportDto(
        Instant from,
        Instant to,
        double mttrMinutes,
        double mtbfHours,
        double pmCompliancePercent,
        long openBacklogCount,
        Map<String, Long> backlogByStatus,
        List<FailureModeStat> failuresByMode) {

    public record FailureModeStat(String code, String name, long count, double avgDowntimeMin) {}
}
