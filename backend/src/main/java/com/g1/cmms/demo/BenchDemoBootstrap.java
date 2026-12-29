package com.g1.cmms.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Seeds the 40-asset injection molding demo plant automatically when booting under the local bench profile. */
@Configuration
@Profile("bench")
public class BenchDemoBootstrap {

    private static final Logger log = LoggerFactory.getLogger(BenchDemoBootstrap.class);

    @Bean
    ApplicationRunner seedDemoPlantOnBenchStart(DemoPlantSeeder seeder) {
        return args -> {
            DemoPlantSeeder.DemoSeedSummary summary = seeder.seedDemoPlant();
            log.info(
                    "Bench profile seeded demo plant: tenant={}, assets={}, workOrders={}, parts={}, pmPlans={}",
                    summary.tenantId(),
                    summary.assets(),
                    summary.workOrders(),
                    summary.parts(),
                    summary.pmPlans());
        };
    }
}
