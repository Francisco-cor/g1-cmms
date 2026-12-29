package com.g1.cmms.reporting.internal;

import com.g1.cmms.reporting.KpiReportDto;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportingService {

    private final JdbcClient jdbc;

    public ReportingService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public KpiReportDto computeKpis(UUID tenantId, Instant from, Instant to) {
        Timestamp tsFrom = Timestamp.from(from);
        Timestamp tsTo = Timestamp.from(to);

        Double avgRepairMin = jdbc.sql("""
                        SELECT COALESCE(AVG(
                            CASE
                                WHEN downtime_min > 0 THEN downtime_min::double precision
                                WHEN started_at IS NOT NULL AND completed_at IS NOT NULL
                                    THEN EXTRACT(EPOCH FROM (completed_at - started_at)) / 60.0
                                ELSE 0
                            END
                        ), 0)
                        FROM work_orders
                        WHERE tenant_id = :tenantId
                          AND type = 'CORRECTIVE'
                          AND status IN ('COMPLETED', 'CLOSED')
                          AND completed_at BETWEEN :from AND :to
                        """)
                .param("tenantId", tenantId)
                .param("from", tsFrom)
                .param("to", tsTo)
                .query(Double.class)
                .single();

        Long correctiveFailures = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM work_orders
                        WHERE tenant_id = :tenantId
                          AND type = 'CORRECTIVE'
                          AND created_at BETWEEN :from AND :to
                        """)
                .param("tenantId", tenantId)
                .param("from", tsFrom)
                .param("to", tsTo)
                .query(Long.class)
                .single();

        double windowHours = Math.max(1.0, Duration.between(from, to).toMinutes() / 60.0);
        double mtbfHours = correctiveFailures > 0 ? windowHours / correctiveFailures : windowHours;

        Long totalPm = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM work_orders
                        WHERE tenant_id = :tenantId
                          AND type = 'PREVENTIVE'
                          AND created_at BETWEEN :from AND :to
                        """)
                .param("tenantId", tenantId)
                .param("from", tsFrom)
                .param("to", tsTo)
                .query(Long.class)
                .single();

        Long completedPmOnTime = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM work_orders
                        WHERE tenant_id = :tenantId
                          AND type = 'PREVENTIVE'
                          AND status IN ('COMPLETED', 'CLOSED')
                          AND created_at BETWEEN :from AND :to
                          AND (due_at IS NULL OR completed_at <= due_at)
                        """)
                .param("tenantId", tenantId)
                .param("from", tsFrom)
                .param("to", tsTo)
                .query(Long.class)
                .single();

        double pmCompliance = totalPm > 0 ? (completedPmOnTime * 100.0) / totalPm : 100.0;

        Map<String, Long> backlogByStatus = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT status, COUNT(*) AS cnt
                        FROM work_orders
                        WHERE tenant_id = :tenantId
                          AND status NOT IN ('COMPLETED', 'CLOSED', 'CANCELLED')
                        GROUP BY status
                        ORDER BY status
                        """)
                .param("tenantId", tenantId)
                .query((rs, i) -> Map.entry(rs.getString("status"), rs.getLong("cnt")))
                .list()
                .forEach(e -> backlogByStatus.put(e.getKey(), e.getValue()));

        long openBacklog =
                backlogByStatus.values().stream().mapToLong(Long::longValue).sum();

        List<KpiReportDto.FailureModeStat> byMode = jdbc.sql("""
                        SELECT ft.code, ft.name, COUNT(*) AS cnt, COALESCE(AVG(wo.downtime_min), 0) AS avg_dt
                        FROM work_orders wo
                        JOIN failure_taxonomy ft ON ft.id = wo.failure_mode_id
                        WHERE wo.tenant_id = :tenantId
                          AND wo.created_at BETWEEN :from AND :to
                        GROUP BY ft.code, ft.name
                        ORDER BY cnt DESC
                        """)
                .param("tenantId", tenantId)
                .param("from", tsFrom)
                .param("to", tsTo)
                .query((rs, i) -> new KpiReportDto.FailureModeStat(
                        rs.getString("code"), rs.getString("name"), rs.getLong("cnt"), rs.getDouble("avg_dt")))
                .list();

        return new KpiReportDto(
                from,
                to,
                Math.round(avgRepairMin * 100.0) / 100.0,
                Math.round(mtbfHours * 100.0) / 100.0,
                Math.round(pmCompliance * 100.0) / 100.0,
                openBacklog,
                backlogByStatus,
                byMode);
    }
}
