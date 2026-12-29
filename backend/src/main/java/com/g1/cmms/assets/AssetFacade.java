package com.g1.cmms.assets;

import java.util.Optional;
import java.util.UUID;

public interface AssetFacade {
    boolean existsForTenant(UUID tenantId, UUID assetId);

    Optional<AssetDto> findById(UUID tenantId, UUID assetId);

    Optional<MeterDto> findMeterById(UUID tenantId, UUID meterId);
}
