package com.g1.cmms.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.PostgresTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class DemoPlantSeederTest extends PostgresTestBase {

    @Autowired
    DemoPlantSeeder seeder;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void seeds40Assets3Lines6MonthsWorkOrdersIdempotently() {
        DemoPlantSeeder.DemoSeedSummary first = seeder.seedDemoPlant();
        assertThat(first.lines()).isEqualTo(3);
        assertThat(first.assets()).isEqualTo(40);
        assertThat(first.workOrders()).isEqualTo(36);
        assertThat(first.parts()).isEqualTo(5);
        assertThat(first.pmPlans()).isEqualTo(6);

        // Idempotent second run produces identical counts
        DemoPlantSeeder.DemoSeedSummary second = seeder.seedDemoPlant();
        assertThat(second).isEqualTo(first);
    }
}
