-- N1 (v1.0.0 GA): Persistent per-tenant feature flags (forced RLS), atomic Idempotency-Key state,
-- safe PM occurrence claiming, and WorkOrder priority constraint (expand-only per ADR-014).

CREATE TABLE tenant_feature_flags (
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    flag_key VARCHAR(128) NOT NULL,
    enabled BOOLEAN NOT NULL,
    updated_by VARCHAR(128) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, flag_key)
);

GRANT SELECT, INSERT, UPDATE, DELETE ON tenant_feature_flags TO g1_app;

ALTER TABLE tenant_feature_flags ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_feature_flags FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_tenant_feature_flags ON tenant_feature_flags
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());

-- Expand idempotency_keys for atomic single-transaction claim-before-mutate
ALTER TABLE idempotency_keys
    ADD COLUMN IF NOT EXISTS state VARCHAR(16) NOT NULL DEFAULT 'COMPLETED'
        CHECK (state IN ('IN_PROGRESS', 'COMPLETED'));

-- Allow pm_occurrences row to be atomically claimed before inserting the work order in the same TX
ALTER TABLE pm_occurrences
    ALTER COLUMN work_order_id DROP NOT NULL;

-- Enforce valid WorkOrder priorities at the database boundary (expand-only NOT VALID -> VALIDATE)
ALTER TABLE work_orders
    ADD CONSTRAINT chk_work_orders_priority
        CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')) NOT VALID;
ALTER TABLE work_orders VALIDATE CONSTRAINT chk_work_orders_priority;
