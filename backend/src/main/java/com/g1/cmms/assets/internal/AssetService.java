package com.g1.cmms.assets.internal;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.AssetFacade;
import com.g1.cmms.assets.AssetModelDto;
import com.g1.cmms.assets.AssetTreeNode;
import com.g1.cmms.assets.MeterDto;
import com.g1.cmms.assets.MeterReadingDto;
import com.g1.cmms.assets.MeterReadingRecordedEvent;
import com.g1.cmms.assets.SiteDto;
import com.g1.cmms.shared.CursorPage;
import com.g1.cmms.shared.DomainException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssetService implements AssetFacade {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    public AssetService(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    public record CreateAssetCommand(
            @Nullable UUID siteId,
            @Nullable UUID parentId,
            @Nullable UUID assetModelId,
            String code,
            String name,
            @Nullable String serial,
            @Nullable String criticality,
            @Nullable String status) {}

    public record PatchAssetCommand(
            @Nullable String name,
            @Nullable String serial,
            @Nullable String criticality,
            @Nullable String status,
            @Nullable UUID parentId) {}

    public record CreateMeterCommand(UUID assetId, String name, String unit) {}

    @Transactional
    public AssetDto createAsset(UUID tenantId, CreateAssetCommand cmd) {
        String criticality = cmd.criticality() != null && !cmd.criticality().isBlank()
                ? cmd.criticality().toUpperCase(Locale.ROOT)
                : "B";
        if (!List.of("A", "B", "C").contains(criticality)) {
            throw new DomainException.BadRequestException("Criticality must be A, B, or C");
        }
        String status = cmd.status() != null && !cmd.status().isBlank() ? cmd.status() : "OPERATIONAL";
        if (cmd.parentId() != null && !existsForTenant(tenantId, cmd.parentId())) {
            throw new DomainException.NotFoundException("Parent asset not found: " + cmd.parentId());
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        try {
            jdbc.sql("""
                    INSERT INTO assets (id, tenant_id, site_id, parent_id, asset_model_id, code, name, serial, criticality, status, created_at, version)
                    VALUES (:id, :tenantId, :siteId, :parentId, :assetModelId, :code, :name, :serial, :criticality, :status, :createdAt, 0)
                    """)
                    .param("id", id)
                    .param("tenantId", tenantId)
                    .param("siteId", cmd.siteId())
                    .param("parentId", cmd.parentId())
                    .param("assetModelId", cmd.assetModelId())
                    .param("code", cmd.code().trim())
                    .param("name", cmd.name().trim())
                    .param("serial", cmd.serial())
                    .param("criticality", criticality)
                    .param("status", status)
                    .param("createdAt", Timestamp.from(now))
                    .update();
        } catch (DataIntegrityViolationException ex) {
            throw new DomainException.ConflictException("Asset code already exists: " + cmd.code());
        }
        return findById(tenantId, id).orElseThrow(() -> new DomainException.NotFoundException("Created asset missing"));
    }

    @Transactional(readOnly = true)
    public CursorPage<AssetDto> listAssets(
            UUID tenantId, @Nullable String status, @Nullable String criticality, @Nullable String cursor, int limit) {
        int safeLimit = Math.clamp(limit, 1, 100);
        UUID afterId = null;
        if (cursor != null && !cursor.isBlank()) {
            try {
                afterId = UUID.fromString(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ex) {
                throw new DomainException.BadRequestException("Invalid cursor");
            }
        }

        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, site_id, parent_id, asset_model_id, code, name, serial, criticality, status, created_at, version
                FROM assets
                WHERE tenant_id = :tenantId
                """);
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = :status");
        }
        if (criticality != null && !criticality.isBlank()) {
            sql.append(" AND criticality = :criticality");
        }
        if (afterId != null) {
            sql.append(" AND id > :afterId");
        }
        sql.append(" ORDER BY id ASC LIMIT :fetchLimit");

        JdbcClient.StatementSpec spec =
                jdbc.sql(sql.toString()).param("tenantId", tenantId).param("fetchLimit", safeLimit + 1);
        if (status != null && !status.isBlank()) {
            spec = spec.param("status", status);
        }
        if (criticality != null && !criticality.isBlank()) {
            spec = spec.param("criticality", criticality);
        }
        if (afterId != null) {
            spec = spec.param("afterId", afterId);
        }

        List<AssetDto> rows = spec.query(this::mapAsset).list();
        String nextCursor = null;
        if (rows.size() > safeLimit) {
            rows = rows.subList(0, safeLimit);
            nextCursor = Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(rows.getLast().id().toString().getBytes(StandardCharsets.UTF_8));
        }
        return new CursorPage<>(rows, nextCursor, safeLimit);
    }

    @Transactional(readOnly = true)
    @Override
    public Optional<AssetDto> findById(UUID tenantId, UUID assetId) {
        return jdbc.sql("""
                        SELECT id, tenant_id, site_id, parent_id, asset_model_id, code, name, serial, criticality, status, created_at, version
                        FROM assets
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId)
                .param("id", assetId)
                .query(this::mapAsset)
                .optional();
    }

    @Transactional(readOnly = true)
    @Override
    public boolean existsForTenant(UUID tenantId, UUID assetId) {
        Integer count = jdbc.sql("SELECT COUNT(*) FROM assets WHERE tenant_id = :tenantId AND id = :id")
                .param("tenantId", tenantId)
                .param("id", assetId)
                .query(Integer.class)
                .single();
        return count > 0;
    }

    @Transactional
    public AssetDto patchAsset(UUID tenantId, UUID assetId, PatchAssetCommand cmd, @Nullable Long expectedVersion) {
        AssetDto current = findById(tenantId, assetId)
                .orElseThrow(() -> new DomainException.NotFoundException("Asset not found: " + assetId));

        if (expectedVersion != null && current.version() != expectedVersion) {
            throw new DomainException.PreconditionFailedException(
                    "ETag mismatch: expected version " + expectedVersion + ", actual " + current.version());
        }

        String newName = cmd.name() != null ? cmd.name().trim() : current.name();
        String newSerial = cmd.serial() != null ? cmd.serial() : current.serial();
        String newCriticality =
                cmd.criticality() != null ? cmd.criticality().toUpperCase(Locale.ROOT) : current.criticality();
        if (!List.of("A", "B", "C").contains(newCriticality)) {
            throw new DomainException.BadRequestException("Criticality must be A, B, or C");
        }
        String newStatus = cmd.status() != null ? cmd.status() : current.status();
        UUID newParent = cmd.parentId() != null ? cmd.parentId() : current.parentId();
        if (assetId.equals(newParent)) {
            throw new DomainException.ConflictException("Asset cannot be its own parent");
        }
        if (cmd.parentId() != null) {
            if (!existsForTenant(tenantId, cmd.parentId())) {
                throw new DomainException.NotFoundException("Parent asset not found: " + cmd.parentId());
            }
            if (isDescendant(tenantId, assetId, cmd.parentId())) {
                throw new DomainException.ConflictException(
                        "Asset hierarchy cycle detected: cannot set descendant " + cmd.parentId() + " as parent");
            }
        }

        int updated = jdbc.sql("""
                        UPDATE assets
                        SET name = :name, serial = :serial, criticality = :criticality, status = :status,
                            parent_id = :parentId, version = version + 1
                        WHERE tenant_id = :tenantId AND id = :id AND version = :version
                        """)
                .param("name", newName)
                .param("serial", newSerial)
                .param("criticality", newCriticality)
                .param("status", newStatus)
                .param("parentId", newParent)
                .param("tenantId", tenantId)
                .param("id", assetId)
                .param("version", current.version())
                .update();

        if (updated == 0) {
            throw new DomainException.PreconditionFailedException(
                    "Concurrent modification detected for asset " + assetId);
        }
        return findById(tenantId, assetId)
                .orElseThrow(() -> new DomainException.NotFoundException("Asset missing after update"));
    }

    @Transactional(readOnly = true)
    public AssetTreeNode getAssetTree(UUID tenantId, UUID rootId) {
        List<AssetDto> subtree = jdbc.sql("""
                        WITH RECURSIVE tree AS (
                            SELECT id, tenant_id, site_id, parent_id, asset_model_id, code, name, serial, criticality, status, created_at, version
                            FROM assets
                            WHERE tenant_id = :tenantId AND id = :rootId
                            UNION ALL
                            SELECT a.id, a.tenant_id, a.site_id, a.parent_id, a.asset_model_id, a.code, a.name, a.serial, a.criticality, a.status, a.created_at, a.version
                            FROM assets a
                            JOIN tree t ON a.parent_id = t.id
                            WHERE a.tenant_id = :tenantId
                        ) CYCLE id SET is_cycle USING path
                        SELECT id, tenant_id, site_id, parent_id, asset_model_id, code, name, serial, criticality, status, created_at, version
                        FROM tree
                        WHERE NOT is_cycle
                        """)
                .param("tenantId", tenantId)
                .param("rootId", rootId)
                .query(this::mapAsset)
                .list();

        if (subtree.isEmpty()) {
            throw new DomainException.NotFoundException("Asset not found: " + rootId);
        }

        Map<UUID, List<AssetDto>> byParent = new HashMap<>();
        AssetDto root = null;
        for (AssetDto a : subtree) {
            if (a.id().equals(rootId)) {
                root = a;
            } else if (a.parentId() != null) {
                byParent.computeIfAbsent(a.parentId(), k -> new ArrayList<>()).add(a);
            }
        }
        if (root == null) {
            throw new DomainException.NotFoundException("Asset root not found: " + rootId);
        }
        return buildNode(root, byParent);
    }

    private boolean isDescendant(UUID tenantId, UUID ancestorId, UUID candidateId) {
        Integer matches = jdbc.sql("""
                        WITH RECURSIVE subtree AS (
                            SELECT id FROM assets WHERE tenant_id = :tenantId AND parent_id = :ancestorId
                            UNION ALL
                            SELECT a.id FROM assets a
                            JOIN subtree s ON a.parent_id = s.id
                            WHERE a.tenant_id = :tenantId
                        ) CYCLE id SET is_cycle USING path
                        SELECT COUNT(*) FROM subtree WHERE NOT is_cycle AND id = :candidateId
                        """)
                .param("tenantId", tenantId)
                .param("ancestorId", ancestorId)
                .param("candidateId", candidateId)
                .query(Integer.class)
                .single();
        return matches > 0;
    }

    private AssetTreeNode buildNode(AssetDto node, Map<UUID, List<AssetDto>> byParent) {
        List<AssetTreeNode> children = byParent.getOrDefault(node.id(), List.of()).stream()
                .map(c -> buildNode(c, byParent))
                .toList();
        return new AssetTreeNode(node, children);
    }

    @Transactional
    public MeterDto createMeter(UUID tenantId, CreateMeterCommand cmd) {
        if (!existsForTenant(tenantId, cmd.assetId())) {
            throw new DomainException.NotFoundException("Asset not found: " + cmd.assetId());
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.sql("""
                        INSERT INTO meters (id, tenant_id, asset_id, name, unit, last_value, created_at)
                        VALUES (:id, :tenantId, :assetId, :name, :unit, 0, :createdAt)
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("assetId", cmd.assetId())
                .param("name", cmd.name().trim())
                .param("unit", cmd.unit().trim())
                .param("createdAt", Timestamp.from(now))
                .update();
        return findMeterById(tenantId, id).orElseThrow(() -> new DomainException.NotFoundException("Meter missing"));
    }

    @Transactional(readOnly = true)
    @Override
    public Optional<MeterDto> findMeterById(UUID tenantId, UUID meterId) {
        return jdbc.sql("""
                        SELECT id, tenant_id, asset_id, name, unit, last_value, created_at
                        FROM meters
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId)
                .param("id", meterId)
                .query(this::mapMeter)
                .optional();
    }

    @Transactional
    public MeterDto recordReading(UUID tenantId, UUID meterId, double value, @Nullable Instant readAt) {
        MeterDto meter = findMeterById(tenantId, meterId)
                .orElseThrow(() -> new DomainException.NotFoundException("Meter not found: " + meterId));
        if (value < 0) {
            throw new DomainException.BadRequestException("Meter reading cannot be negative");
        }
        Instant ts = readAt != null ? readAt : Instant.now();
        jdbc.sql("""
                        INSERT INTO meter_readings (id, tenant_id, meter_id, value, read_at)
                        VALUES (:id, :tenantId, :meterId, :value, :readAt)
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("meterId", meterId)
                .param("value", value)
                .param("readAt", Timestamp.from(ts))
                .update();

        jdbc.sql("UPDATE meters SET last_value = :val WHERE tenant_id = :tenantId AND id = :id")
                .param("val", value)
                .param("tenantId", tenantId)
                .param("id", meterId)
                .update();

        events.publishEvent(new MeterReadingRecordedEvent(tenantId, meterId, meter.assetId(), value, ts));
        return findMeterById(tenantId, meterId).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<MeterReadingDto> listMeterReadings(UUID tenantId, UUID meterId, int limit) {
        if (findMeterById(tenantId, meterId).isEmpty()) {
            throw new DomainException.NotFoundException("Meter not found: " + meterId);
        }
        int safeLimit = Math.clamp(limit, 1, 200);
        return jdbc.sql("""
                        SELECT id, meter_id, value, read_at
                        FROM meter_readings
                        WHERE tenant_id = :tenantId AND meter_id = :meterId
                        ORDER BY read_at DESC
                        LIMIT :lim
                        """)
                .param("tenantId", tenantId)
                .param("meterId", meterId)
                .param("lim", safeLimit)
                .query((rs, i) -> new MeterReadingDto(
                        rs.getObject("id", UUID.class),
                        rs.getObject("meter_id", UUID.class),
                        rs.getDouble("value"),
                        rs.getTimestamp("read_at").toInstant()))
                .list();
    }

    @Transactional
    public SiteDto createSite(UUID tenantId, String name) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.sql("INSERT INTO sites (id, tenant_id, name, created_at) VALUES (:id, :t, :name, :at)")
                .param("id", id)
                .param("t", tenantId)
                .param("name", name.trim())
                .param("at", Timestamp.from(now))
                .update();
        return new SiteDto(id, tenantId, name.trim(), now);
    }

    @Transactional(readOnly = true)
    public List<SiteDto> listSites(UUID tenantId) {
        return jdbc.sql("SELECT id, tenant_id, name, created_at FROM sites WHERE tenant_id = :t ORDER BY name")
                .param("t", tenantId)
                .query((rs, i) -> new SiteDto(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("name"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    @Transactional
    public AssetModelDto createAssetModel(UUID tenantId, String manufacturer, String model) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        try {
            jdbc.sql("""
                            INSERT INTO asset_models (id, tenant_id, manufacturer, model, created_at)
                            VALUES (:id, :t, :mfr, :model, :at)
                            """)
                    .param("id", id)
                    .param("t", tenantId)
                    .param("mfr", manufacturer.trim())
                    .param("model", model.trim())
                    .param("at", Timestamp.from(now))
                    .update();
        } catch (DataIntegrityViolationException ex) {
            throw new DomainException.ConflictException("Asset model already exists: " + manufacturer + " " + model);
        }
        return new AssetModelDto(id, tenantId, manufacturer.trim(), model.trim(), now);
    }

    @Transactional(readOnly = true)
    public List<AssetModelDto> listAssetModels(UUID tenantId) {
        return jdbc.sql("""
                        SELECT id, tenant_id, manufacturer, model, created_at
                        FROM asset_models
                        WHERE tenant_id = :t
                        ORDER BY manufacturer, model
                        """)
                .param("t", tenantId)
                .query((rs, i) -> new AssetModelDto(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("manufacturer"),
                        rs.getString("model"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    private AssetDto mapAsset(ResultSet rs, int rowNum) throws SQLException {
        return new AssetDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("site_id", UUID.class),
                rs.getObject("parent_id", UUID.class),
                rs.getObject("asset_model_id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("serial"),
                rs.getString("criticality").trim(),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getLong("version"));
    }

    private MeterDto mapMeter(ResultSet rs, int rowNum) throws SQLException {
        return new MeterDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("asset_id", UUID.class),
                rs.getString("name"),
                rs.getString("unit"),
                rs.getDouble("last_value"),
                rs.getTimestamp("created_at").toInstant());
    }
}
