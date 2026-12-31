package com.g1.cmms.preventive.internal;

import com.g1.cmms.assets.AssetFacade;
import com.g1.cmms.assets.MeterReadingRecordedEvent;
import com.g1.cmms.preventive.PmPlanDto;
import com.g1.cmms.preventive.PmPreviewItem;
import com.g1.cmms.preventive.RruleScheduler;
import com.g1.cmms.preventive.TriggerType;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderFacade;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class PreventiveService {

    private static final Logger log = LoggerFactory.getLogger(PreventiveService.class);
    private static final int MAX_METER_CATCHUP_BUCKETS = 10;

    private final JdbcClient jdbc;
    private final AssetFacade assetFacade;
    private final WorkOrderFacade workOrderFacade;
    private final ObjectMapper objectMapper;

    public PreventiveService(
            JdbcClient jdbc, AssetFacade assetFacade, WorkOrderFacade workOrderFacade, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.assetFacade = assetFacade;
        this.workOrderFacade = workOrderFacade;
        this.objectMapper = objectMapper;
    }

    public record CreatePmPlanCommand(
            UUID assetId,
            String name,
            TriggerType triggerType,
            @Nullable String rrule,
            @Nullable UUID meterId,
            @Nullable Double everyUnits,
            int leadDays,
            @Nullable List<String> taskTemplate,
            @Nullable Instant nextDueAt) {}

    @Transactional
    public PmPlanDto createPlan(UUID tenantId, CreatePmPlanCommand cmd) {
        if (!assetFacade.existsForTenant(tenantId, cmd.assetId())) {
            throw new DomainException.NotFoundException("Asset not found: " + cmd.assetId());
        }
        if (cmd.leadDays() < 0) {
            throw new DomainException.BadRequestException("leadDays must be >= 0");
        }
        Instant nextDue = cmd.nextDueAt();
        if (cmd.triggerType() == TriggerType.CALENDAR) {
            if (cmd.rrule() == null || cmd.rrule().isBlank()) {
                throw new DomainException.BadRequestException("CALENDAR plan requires rrule");
            }
            Instant anchor = nextDue != null ? nextDue : Instant.now().truncatedTo(ChronoUnit.DAYS);
            RruleScheduler.nextAfter(anchor, cmd.rrule()); // validate rrule syntax
            nextDue = anchor;
        } else {
            if (cmd.meterId() == null || cmd.everyUnits() == null || cmd.everyUnits() <= 0) {
                throw new DomainException.BadRequestException("METER plan requires meterId and positive everyUnits");
            }
            if (assetFacade.findMeterById(tenantId, cmd.meterId()).isEmpty()) {
                throw new DomainException.NotFoundException("Meter not found: " + cmd.meterId());
            }
        }

        UUID id = UUID.randomUUID();
        List<String> tasks = cmd.taskTemplate() != null ? cmd.taskTemplate() : List.of();
        String tasksJson = objectMapper.writeValueAsString(tasks);

        jdbc.sql("""
                        INSERT INTO pm_plans (
                            id, tenant_id, asset_id, name, trigger_type, rrule, meter_id,
                            every_units, last_triggered_reading, lead_days, task_template, next_due_at, active
                        )
                        VALUES (
                            :id, :tenantId, :assetId, :name, :triggerType, :rrule, :meterId,
                            :everyUnits, 0, :leadDays, CAST(:taskTemplate AS jsonb), :nextDueAt, true
                        )
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("assetId", cmd.assetId())
                .param("name", cmd.name().trim())
                .param("triggerType", cmd.triggerType().name())
                .param("rrule", cmd.rrule())
                .param("meterId", cmd.meterId())
                .param("everyUnits", cmd.everyUnits())
                .param("leadDays", cmd.leadDays())
                .param("taskTemplate", tasksJson)
                .param("nextDueAt", nextDue != null ? Timestamp.from(nextDue) : null)
                .update();

        return findById(tenantId, id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<PmPlanDto> listPlans(UUID tenantId) {
        return jdbc.sql("""
                        SELECT id, tenant_id, asset_id, name, trigger_type, rrule, meter_id, every_units,
                               lead_days, task_template::text AS task_template_json, next_due_at, active
                        FROM pm_plans
                        WHERE tenant_id = :tenantId
                        ORDER BY created_at DESC
                        """).param("tenantId", tenantId).query(this::mapPlan).list();
    }

    @Transactional(readOnly = true)
    public Optional<PmPlanDto> findById(UUID tenantId, UUID id) {
        return jdbc.sql("""
                        SELECT id, tenant_id, asset_id, name, trigger_type, rrule, meter_id, every_units,
                               lead_days, task_template::text AS task_template_json, next_due_at, active
                        FROM pm_plans
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId)
                .param("id", id)
                .query(this::mapPlan)
                .optional();
    }

    @Transactional(readOnly = true)
    public List<PmPreviewItem> previewPlan(UUID tenantId, UUID planId, Instant from, Instant to) {
        PmPlanDto plan = findById(tenantId, planId)
                .orElseThrow(() -> new DomainException.NotFoundException("PM plan not found: " + planId));
        if (plan.triggerType() != TriggerType.CALENDAR || plan.rrule() == null || plan.nextDueAt() == null) {
            return List.of();
        }
        return RruleScheduler.preview(plan.nextDueAt(), plan.rrule(), from, to);
    }

    /**
     * Generates due calendar preventive work orders idempotently for a single tenant.
     * Running multiple times with the same clock produces zero duplicates due to UNIQUE(pm_plan_id, due_key).
     */
    @Transactional
    public List<WorkOrderDto> generateDueCalendarWorkOrders(UUID tenantId, Instant now) {
        List<PmPlanDto> plans =
                jdbc.sql("""
                        SELECT id, tenant_id, asset_id, name, trigger_type, rrule, meter_id, every_units,
                               lead_days, task_template::text AS task_template_json, next_due_at, active
                        FROM pm_plans
                        WHERE tenant_id = :tenantId
                          AND active = true
                          AND trigger_type = 'CALENDAR'
                          AND next_due_at IS NOT NULL
                        """).param("tenantId", tenantId).query(this::mapPlan).list();

        List<WorkOrderDto> generated = new ArrayList<>();
        for (PmPlanDto plan : plans) {
            Instant dueAt = plan.nextDueAt();
            if (dueAt == null || plan.rrule() == null) {
                continue;
            }
            Instant horizon = now.plus(plan.leadDays(), ChronoUnit.DAYS);
            if (!dueAt.isAfter(horizon)) {
                String dueKey = dueAt.atZone(ZoneOffset.UTC).toLocalDate().toString();
                Optional<WorkOrderDto> wo = createOccurrenceIfAbsent(tenantId, plan, dueKey, dueAt);
                if (wo.isPresent()) {
                    generated.add(wo.get());
                }
                Instant nextDue = RruleScheduler.nextAfter(dueAt, plan.rrule());
                jdbc.sql("UPDATE pm_plans SET next_due_at = :nextDue WHERE tenant_id = :tenantId AND id = :id")
                        .param("nextDue", Timestamp.from(nextDue))
                        .param("tenantId", tenantId)
                        .param("id", plan.id())
                        .update();
            }
        }
        return generated;
    }

    @EventListener
    @Transactional
    public void onMeterReading(MeterReadingRecordedEvent event) {
        List<MeterPlanRow> meterPlans = jdbc.sql("""
                        SELECT id, tenant_id, asset_id, name, trigger_type, rrule, meter_id, every_units,
                               COALESCE(last_triggered_reading, 0) AS last_triggered_reading,
                               lead_days, task_template::text AS task_template_json, next_due_at, active
                        FROM pm_plans
                        WHERE tenant_id = :tenantId
                          AND active = true
                          AND trigger_type = 'METER'
                          AND meter_id = :meterId
                        """)
                .param("tenantId", event.tenantId())
                .param("meterId", event.meterId())
                .query((rs, i) -> new MeterPlanRow(mapPlan(rs, i), rs.getDouble("last_triggered_reading")))
                .list();

        for (MeterPlanRow row : meterPlans) {
            PmPlanDto plan = row.plan();
            Double every = plan.everyUnits();
            if (every == null || every <= 0) {
                continue;
            }
            long endBucket = (long) Math.floor(event.value() / every);
            long previousBucket = (long) Math.floor(row.lastTriggeredReading() / every);
            if (endBucket < 1 || endBucket <= previousBucket) {
                continue;
            }
            long startBucket = Math.max(1L, previousBucket + 1L);
            if (endBucket - startBucket + 1 > MAX_METER_CATCHUP_BUCKETS) {
                log.warn(
                        "Meter reading jump for plan {} spans {} buckets; capping catch-up to latest {}",
                        plan.id(),
                        endBucket - startBucket + 1,
                        MAX_METER_CATCHUP_BUCKETS);
                startBucket = endBucket - MAX_METER_CATCHUP_BUCKETS + 1;
            }
            for (long b = startBucket; b <= endBucket; b++) {
                String dueKey = "METER-" + b;
                createOccurrenceIfAbsent(event.tenantId(), plan, dueKey, event.readAt());
            }
            jdbc.sql("""
                            UPDATE pm_plans
                            SET last_triggered_reading = GREATEST(COALESCE(last_triggered_reading, 0), :val)
                            WHERE tenant_id = :tenantId AND id = :id
                            """)
                    .param("val", endBucket * every)
                    .param("tenantId", event.tenantId())
                    .param("id", plan.id())
                    .update();
        }
    }

    private record MeterPlanRow(PmPlanDto plan, double lastTriggeredReading) {}

    @Transactional
    public PmPlanDto patchPlan(
            UUID tenantId,
            UUID planId,
            @Nullable String name,
            @Nullable Boolean active,
            @Nullable Integer leadDays,
            @Nullable String rrule) {
        PmPlanDto current = findById(tenantId, planId)
                .orElseThrow(() -> new DomainException.NotFoundException("PM plan not found: " + planId));
        int nextLeadDays = leadDays != null ? leadDays : current.leadDays();
        if (nextLeadDays < 0) {
            throw new DomainException.BadRequestException("leadDays must be >= 0");
        }
        String nextRrule = rrule != null ? rrule : current.rrule();
        if (current.triggerType() == TriggerType.CALENDAR && nextRrule != null) {
            RruleScheduler.nextAfter(Instant.now(), nextRrule);
        }
        String nextName = name != null && !name.isBlank() ? name.trim() : current.name();
        boolean nextActive = active != null ? active : current.active();

        jdbc.sql("""
                        UPDATE pm_plans
                        SET name = :name, active = :active, lead_days = :leadDays, rrule = :rrule
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("name", nextName)
                .param("active", nextActive)
                .param("leadDays", nextLeadDays)
                .param("rrule", nextRrule)
                .param("tenantId", tenantId)
                .param("id", planId)
                .update();
        return findById(tenantId, planId).orElseThrow();
    }

    private Optional<WorkOrderDto> createOccurrenceIfAbsent(
            UUID tenantId, PmPlanDto plan, String dueKey, Instant dueAt) {
        // Atomically claim (pm_plan_id, due_key) first so concurrent runs never abort the PG transaction or create
        // orphan WOs
        Optional<UUID> claimedId = jdbc.sql("""
                        INSERT INTO pm_occurrences (id, tenant_id, pm_plan_id, due_key)
                        VALUES (:id, :tenantId, :planId, :dueKey)
                        ON CONFLICT (pm_plan_id, due_key) DO NOTHING
                        RETURNING id
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("planId", plan.id())
                .param("dueKey", dueKey)
                .query(UUID.class)
                .optional();
        if (claimedId.isEmpty()) {
            return Optional.empty();
        }

        WorkOrderDto wo = workOrderFacade.createPreventiveWorkOrder(
                tenantId,
                plan.assetId(),
                "[PM] " + plan.name() + " (" + dueKey + ")",
                "Generated automatically from PM plan " + plan.name(),
                dueAt,
                plan.taskTemplate(),
                "pm-scheduler");

        jdbc.sql("""
                        UPDATE pm_occurrences
                        SET work_order_id = :woId
                        WHERE tenant_id = :tenantId AND id = :occId
                        """)
                .param("woId", wo.id())
                .param("tenantId", tenantId)
                .param("occId", claimedId.get())
                .update();
        return Optional.of(wo);
    }

    private PmPlanDto mapPlan(ResultSet rs, int i) throws SQLException {
        String tasksJson = rs.getString("task_template_json");
        List<String> tasks = tasksJson != null && !tasksJson.isBlank()
                ? objectMapper.readValue(tasksJson, new TypeReference<List<String>>() {})
                : List.of();
        Timestamp nextDue = rs.getTimestamp("next_due_at");
        Object everyObj = rs.getObject("every_units");
        Double everyUnits = everyObj != null ? ((Number) everyObj).doubleValue() : null;
        return new PmPlanDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("asset_id", UUID.class),
                rs.getString("name"),
                TriggerType.valueOf(rs.getString("trigger_type")),
                rs.getString("rrule"),
                rs.getObject("meter_id", UUID.class),
                everyUnits,
                rs.getInt("lead_days"),
                tasks,
                nextDue != null ? nextDue.toInstant() : null,
                rs.getBoolean("active"));
    }
}
