-- F6: G2 Suggestions contract, Per-tenant metering & quotas, verifiable tenant purge receipts

CREATE TABLE suggestions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    work_order_id UUID NOT NULL REFERENCES work_orders(id),
    source VARCHAR(64) NOT NULL DEFAULT 'G2-ASSISTANT',
    model_version VARCHAR(64) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    decided_by VARCHAR(128),
    decided_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_suggestions_wo ON suggestions(tenant_id, work_order_id, created_at DESC);

CREATE TABLE tenant_quotas (
    tenant_id UUID PRIMARY KEY REFERENCES tenants(id),
    isolation_tier VARCHAR(16) NOT NULL DEFAULT 'POOL' CHECK (isolation_tier IN ('POOL', 'BRIDGE', 'SILO')),
    max_work_orders_month INTEGER NOT NULL DEFAULT 1000,
    max_storage_mb INTEGER NOT NULL DEFAULT 5120,
    max_ai_calls_month INTEGER NOT NULL DEFAULT 500
);

CREATE TABLE tenant_usage_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    metric VARCHAR(32) NOT NULL CHECK (metric IN ('WORK_ORDER', 'STORAGE_MB', 'AI_SUGGESTION')),
    quantity BIGINT NOT NULL CHECK (quantity > 0),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_usage_tenant_metric ON tenant_usage_events(tenant_id, metric, recorded_at DESC);

-- Compliance receipt table (retains cryptographic proof after tenant data purge; not tenant-scoped RLS)
CREATE TABLE tenant_deletion_receipts (
    id UUID PRIMARY KEY,
    purged_tenant_id UUID NOT NULL,
    deleted_by VARCHAR(128) NOT NULL,
    deleted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    tables_purged JSONB NOT NULL,
    s3_prefix VARCHAR(255) NOT NULL,
    receipt_sha256 VARCHAR(64) NOT NULL
);

GRANT SELECT, INSERT, UPDATE, DELETE ON suggestions, tenant_quotas, tenant_usage_events, tenant_deletion_receipts TO g1_app;

-- Enforce FORCED RLS on all new tenant-scoped tables (100% coverage invariant)
ALTER TABLE suggestions ENABLE ROW LEVEL SECURITY;
ALTER TABLE suggestions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_suggestions ON suggestions
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());

ALTER TABLE tenant_quotas ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_quotas FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_tenant_quotas ON tenant_quotas
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());

ALTER TABLE tenant_usage_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_usage_events FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_tenant_usage_events ON tenant_usage_events
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());
