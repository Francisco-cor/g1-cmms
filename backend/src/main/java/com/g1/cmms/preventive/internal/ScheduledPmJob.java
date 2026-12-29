package com.g1.cmms.preventive.internal;

import com.g1.cmms.tenancy.TenantJobRunner;
import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Distributed-locked PM generator ensuring only one ECS task executes the schedule per tick (F4).
 */
@Component
public class ScheduledPmJob {

    private static final Logger log = LoggerFactory.getLogger(ScheduledPmJob.class);

    private final TenantJobRunner tenantJobRunner;
    private final PreventiveService preventiveService;

    public ScheduledPmJob(TenantJobRunner tenantJobRunner, PreventiveService preventiveService) {
        this.tenantJobRunner = tenantJobRunner;
        this.preventiveService = preventiveService;
    }

    @Scheduled(cron = "${g1.pm.schedule-cron:0 0 * * * *}")
    @SchedulerLock(name = "pm_generator_job", lockAtLeastFor = "PT30S", lockAtMostFor = "PT5M")
    public void runHourly() {
        Instant now = Instant.now();
        tenantJobRunner.runForEachTenant("pm-scheduler", tenantId -> {
            int created = preventiveService
                    .generateDueCalendarWorkOrders(tenantId, now)
                    .size();
            if (created > 0) {
                log.info("Generated {} preventive work orders for tenant {}", created, tenantId);
            }
        });
    }
}
