package com.g1.cmms.inventory.internal;

import com.g1.cmms.inventory.InventoryFacade;
import com.g1.cmms.inventory.PartAction;
import com.g1.cmms.inventory.PartBelowReorderPointEvent;
import com.g1.cmms.inventory.PartDto;
import com.g1.cmms.inventory.StockLevelDto;
import com.g1.cmms.inventory.StockMovementDto;
import com.g1.cmms.shared.DomainException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService implements InventoryFacade {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    public InventoryService(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    public record StockLocationDto(UUID id, UUID tenantId, String name) {}

    @Transactional
    public PartDto createPart(UUID tenantId, String sku, String name, String unit, int reorderPoint) {
        if (reorderPoint < 0) {
            throw new DomainException.BadRequestException("Reorder point must be >= 0");
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        try {
            jdbc.sql("""
                    INSERT INTO parts (id, tenant_id, sku, name, unit, reorder_point, created_at)
                    VALUES (:id, :tenantId, :sku, :name, :unit, :reorderPoint, :createdAt)
                    """)
                    .param("id", id)
                    .param("tenantId", tenantId)
                    .param("sku", sku.trim())
                    .param("name", name.trim())
                    .param("unit", unit.trim())
                    .param("reorderPoint", reorderPoint)
                    .param("createdAt", Timestamp.from(now))
                    .update();
        } catch (DataIntegrityViolationException ex) {
            throw new DomainException.ConflictException("SKU already exists: " + sku);
        }
        return findPart(tenantId, id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<PartDto> listParts(UUID tenantId) {
        return jdbc.sql("""
                        SELECT id, tenant_id, sku, name, unit, reorder_point, created_at
                        FROM parts
                        WHERE tenant_id = :tenantId
                        ORDER BY sku ASC
                        """).param("tenantId", tenantId).query(this::mapPart).list();
    }

    @Transactional(readOnly = true)
    public Optional<PartDto> findPart(UUID tenantId, UUID partId) {
        return jdbc.sql("""
                        SELECT id, tenant_id, sku, name, unit, reorder_point, created_at
                        FROM parts
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId)
                .param("id", partId)
                .query(this::mapPart)
                .optional();
    }

    @Transactional
    public StockLocationDto createLocation(UUID tenantId, String name) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("INSERT INTO stock_locations (id, tenant_id, name) VALUES (:id, :tenantId, :name)")
                    .param("id", id)
                    .param("tenantId", tenantId)
                    .param("name", name.trim())
                    .update();
        } catch (DataIntegrityViolationException ex) {
            throw new DomainException.ConflictException("Location already exists: " + name);
        }
        return new StockLocationDto(id, tenantId, name.trim());
    }

    @Transactional(readOnly = true)
    public List<StockLocationDto> listLocations(UUID tenantId) {
        return jdbc.sql("SELECT id, tenant_id, name FROM stock_locations WHERE tenant_id = :tenantId ORDER BY name")
                .param("tenantId", tenantId)
                .query((rs, i) -> new StockLocationDto(
                        rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("name")))
                .list();
    }

    @Transactional
    public StockLevelDto receiveStock(UUID tenantId, UUID partId, UUID locationId, int qty, String actor) {
        if (qty <= 0) {
            throw new DomainException.BadRequestException("Receipt quantity must be > 0");
        }
        ensurePartAndLocation(tenantId, partId, locationId);

        jdbc.sql("""
                        INSERT INTO stock_levels (tenant_id, part_id, location_id, qty, reserved)
                        VALUES (:tenantId, :partId, :locationId, :qty, 0)
                        ON CONFLICT (part_id, location_id)
                        DO UPDATE SET qty = stock_levels.qty + :qty
                        """)
                .param("tenantId", tenantId)
                .param("partId", partId)
                .param("locationId", locationId)
                .param("qty", qty)
                .update();

        appendMovement(tenantId, partId, locationId, qty, "RECEIPT", null, actor);
        return getLevel(tenantId, partId, locationId).orElseThrow();
    }

    @Transactional
    @Override
    public StockLevelDto applyWorkOrderPartAction(
            UUID tenantId, UUID workOrderId, UUID partId, UUID locationId, int qty, PartAction action, String actor) {
        if (qty <= 0) {
            throw new DomainException.BadRequestException("Quantity must be > 0");
        }
        PartDto part = findPart(tenantId, partId)
                .orElseThrow(() -> new DomainException.NotFoundException("Part not found: " + partId));
        ensureLocation(tenantId, locationId);

        int updated = switch (action) {
            case RESERVE ->
                jdbc.sql("""
                            UPDATE stock_levels
                            SET reserved = reserved + :n
                            WHERE tenant_id = :tenantId AND part_id = :partId AND location_id = :locationId
                              AND (qty - reserved) >= :n
                            """)
                        .param("n", qty)
                        .param("tenantId", tenantId)
                        .param("partId", partId)
                        .param("locationId", locationId)
                        .update();
            case RELEASE ->
                jdbc.sql("""
                            UPDATE stock_levels
                            SET reserved = reserved - :n
                            WHERE tenant_id = :tenantId AND part_id = :partId AND location_id = :locationId
                              AND reserved >= :n
                            """)
                        .param("n", qty)
                        .param("tenantId", tenantId)
                        .param("partId", partId)
                        .param("locationId", locationId)
                        .update();
            case ISSUE ->
                jdbc.sql("""
                            UPDATE stock_levels
                            SET qty = qty - :n,
                                reserved = GREATEST(0, reserved - :n)
                            WHERE tenant_id = :tenantId AND part_id = :partId AND location_id = :locationId
                              AND qty >= :n
                              AND (qty - :n) >= GREATEST(0, reserved - :n)
                            """)
                        .param("n", qty)
                        .param("tenantId", tenantId)
                        .param("partId", partId)
                        .param("locationId", locationId)
                        .update();
        };

        if (updated == 0) {
            throw new DomainException.ConflictException(
                    "Insufficient stock for " + action + " of " + qty + " units on part " + part.sku());
        }

        int signedQty = action == PartAction.ISSUE ? -qty : qty;
        appendMovement(tenantId, partId, locationId, signedQty, action.name(), workOrderId, actor);

        StockLevelDto level = getLevel(tenantId, partId, locationId).orElseThrow();
        if (action == PartAction.ISSUE && level.qty() <= part.reorderPoint()) {
            events.publishEvent(new PartBelowReorderPointEvent(
                    UUID.randomUUID(),
                    tenantId,
                    part.id(),
                    part.sku(),
                    level.qty(),
                    part.reorderPoint(),
                    Instant.now()));
        }
        return level;
    }

    @Transactional(readOnly = true)
    public Optional<StockLevelDto> getLevel(UUID tenantId, UUID partId, UUID locationId) {
        return jdbc.sql("""
                        SELECT part_id, location_id, qty, reserved
                        FROM stock_levels
                        WHERE tenant_id = :tenantId AND part_id = :partId AND location_id = :locationId
                        """)
                .param("tenantId", tenantId)
                .param("partId", partId)
                .param("locationId", locationId)
                .query((rs, i) -> new StockLevelDto(
                        rs.getObject("part_id", UUID.class),
                        rs.getObject("location_id", UUID.class),
                        rs.getInt("qty"),
                        rs.getInt("reserved")))
                .optional();
    }

    @Transactional(readOnly = true)
    public List<StockMovementDto> listMovements(UUID tenantId, UUID partId) {
        if (findPart(tenantId, partId).isEmpty()) {
            throw new DomainException.NotFoundException("Part not found: " + partId);
        }
        return jdbc.sql("""
                        SELECT id, tenant_id, part_id, location_id, qty, reason, work_order_id, actor, at
                        FROM stock_movements
                        WHERE tenant_id = :tenantId AND part_id = :partId
                        ORDER BY at DESC
                        """)
                .param("tenantId", tenantId)
                .param("partId", partId)
                .query(this::mapMovement)
                .list();
    }

    private void appendMovement(
            UUID tenantId,
            UUID partId,
            UUID locationId,
            int qty,
            String reason,
            @Nullable UUID workOrderId,
            String actor) {
        jdbc.sql("""
                        INSERT INTO stock_movements (id, tenant_id, part_id, location_id, qty, reason, work_order_id, actor, at)
                        VALUES (:id, :tenantId, :partId, :locationId, :qty, :reason, :workOrderId, :actor, :at)
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("partId", partId)
                .param("locationId", locationId)
                .param("qty", qty)
                .param("reason", reason)
                .param("workOrderId", workOrderId)
                .param("actor", actor)
                .param("at", Timestamp.from(Instant.now()))
                .update();
    }

    private void ensurePartAndLocation(UUID tenantId, UUID partId, UUID locationId) {
        if (findPart(tenantId, partId).isEmpty()) {
            throw new DomainException.NotFoundException("Part not found: " + partId);
        }
        ensureLocation(tenantId, locationId);
    }

    private void ensureLocation(UUID tenantId, UUID locationId) {
        Integer count = jdbc.sql("SELECT COUNT(*) FROM stock_locations WHERE tenant_id = :tenantId AND id = :id")
                .param("tenantId", tenantId)
                .param("id", locationId)
                .query(Integer.class)
                .single();
        if (count == 0) {
            throw new DomainException.NotFoundException("Stock location not found: " + locationId);
        }
    }

    private PartDto mapPart(ResultSet rs, int i) throws SQLException {
        return new PartDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("sku"),
                rs.getString("name"),
                rs.getString("unit"),
                rs.getInt("reorder_point"),
                rs.getTimestamp("created_at").toInstant());
    }

    private StockMovementDto mapMovement(ResultSet rs, int i) throws SQLException {
        return new StockMovementDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("part_id", UUID.class),
                rs.getObject("location_id", UUID.class),
                rs.getInt("qty"),
                rs.getString("reason"),
                rs.getObject("work_order_id", UUID.class),
                rs.getString("actor"),
                rs.getTimestamp("at").toInstant());
    }
}
