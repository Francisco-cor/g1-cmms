package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.asset.Asset;
import com.g1.cmms.asset.AssetController;
import com.g1.cmms.asset.AssetRepository;
import com.g1.cmms.workorder.WorkOrder;
import com.g1.cmms.workorder.WorkOrderController;
import com.g1.cmms.workorder.WorkOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
class F0CrudIntegrationTest {

    @DynamicPropertySource
    static void dbProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("G1_TEST_DB_URL", "jdbc:postgresql://localhost:5439/g1_test"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("G1_TEST_DB_USER", "g1_owner"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("G1_TEST_DB_PASSWORD", "g1_owner_pass"));
    }

    @Autowired
    AssetController assetController;

    @Autowired
    WorkOrderController workOrderController;

    @Autowired
    WorkOrderRepository workOrderRepository;

    @Autowired
    AssetRepository assetRepository;

    @BeforeEach
    void cleanup() {
        workOrderRepository.deleteAll();
        assetRepository.deleteAll();
    }

    @Test
    void crudAssetAndWorkOrder() {
        Asset created = assetController.create(new AssetController.CreateAssetRequest("INJ-001", "Injection Press #1", "OPERATIONAL"));
        assertThat(created.getId()).isNotNull();
        assertThat(assetController.list()).hasSize(1);

        WorkOrder wo = workOrderController.create(new WorkOrderController.CreateWorkOrderRequest(
                created.getId(), "Hydraulic leak inspection", "Check main seal", "OPEN", "HIGH"));
        assertThat(wo.getId()).isNotNull();
        assertThat(workOrderController.list()).hasSize(1);

        workOrderController.delete(wo.getId());
        assetController.delete(created.getId());
        assertThat(assetController.list()).isEmpty();
    }
}
