package com.g1.cmms.tenancy;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CounterService {

    private final JdbcClient jdbc;

    public CounterService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public long nextValue(UUID tenantId, String counterName) {
        Long value = jdbc.sql("""
                        INSERT INTO counters (tenant_id, name, value)
                        VALUES (:tenantId, :name, 1)
                        ON CONFLICT (tenant_id, name)
                        DO UPDATE SET value = counters.value + 1
                        RETURNING value
                        """)
                .param("tenantId", tenantId)
                .param("name", counterName)
                .query(Long.class)
                .single();
        return value;
    }

    @Transactional
    public String nextWorkOrderNumber(UUID tenantId) {
        long seq = nextValue(tenantId, "work_order");
        return String.format("WO-%06d", seq);
    }
}
