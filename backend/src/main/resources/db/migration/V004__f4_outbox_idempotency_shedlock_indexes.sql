-- F4: Transactional Outbox, Idempotency-Key store, ShedLock, and composite performance indexes

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    event_type VARCHAR(128) NOT NULL,
    aggregate_id VARCHAR(128) NOT NULL,
    schema_version VARCHAR(32) NOT NULL DEFAULT '1.0',
    payload JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    attempts INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX idx_outbox_pending ON outbox_events(tenant_id, status, created_at) WHERE status = 'PENDING';

CREATE TABLE idempotency_keys (
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status INTEGER NOT NULL,
    response_body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (tenant_id, key)
);
CREATE INDEX idx_idempotency_expires ON idempotency_keys(expires_at);

CREATE TABLE shedlock (
    name VARCHAR(64) PRIMARY KEY,
    lock_until TIMESTAMPTZ NOT NULL,
    locked_at TIMESTAMPTZ NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);

-- Composite indexes for shift-change read/write workload
CREATE INDEX idx_work_orders_tenant_status_due ON work_orders(tenant_id, status, due_at);
CREATE INDEX idx_work_orders_tenant_created ON work_orders(tenant_id, created_at DESC);

GRANT SELECT, INSERT, UPDATE, DELETE ON outbox_events, idempotency_keys, shedlock TO g1_app;

-- Enforce FORCED RLS on new tenant-scoped tables (100% coverage invariant)
ALTER TABLE outbox_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE outbox_events FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_outbox_events ON outbox_events
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());

ALTER TABLE idempotency_keys ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_keys FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_idempotency_keys ON idempotency_keys
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());
