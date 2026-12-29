-- F1: Core CMMS Domain Schema (expand/contract evolution from V001)
-- Tenants & counters
CREATE TABLE tenants (
    id UUID PRIMARY KEY,
    slug VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    plan VARCHAR(32) NOT NULL DEFAULT 'STANDARD',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO tenants (id, slug, name, plan)
VALUES ('00000000-0000-0000-0000-000000000001', 'default', 'Default Plant', 'STANDARD');

CREATE TABLE counters (
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    name VARCHAR(64) NOT NULL,
    value BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, name)
);

-- Sites & Asset Models
CREATE TABLE sites (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    name VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE asset_models (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    manufacturer VARCHAR(128) NOT NULL,
    model VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, manufacturer, model)
);

-- Expand F0 assets table safely (expand/contract)
ALTER TABLE assets DROP CONSTRAINT IF EXISTS assets_code_key;
ALTER TABLE assets
    ADD COLUMN tenant_id UUID NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001' REFERENCES tenants(id),
    ADD COLUMN site_id UUID REFERENCES sites(id),
    ADD COLUMN parent_id UUID REFERENCES assets(id),
    ADD COLUMN asset_model_id UUID REFERENCES asset_models(id),
    ADD COLUMN serial VARCHAR(128),
    ADD COLUMN criticality CHAR(1) NOT NULL DEFAULT 'B' CHECK (criticality IN ('A', 'B', 'C')),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE assets ADD CONSTRAINT uq_assets_tenant_code UNIQUE (tenant_id, code);
CREATE INDEX idx_assets_tenant_parent ON assets(tenant_id, parent_id);
CREATE INDEX idx_assets_tenant_site ON assets(tenant_id, site_id);

-- Meters & Readings
CREATE TABLE meters (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    asset_id UUID NOT NULL REFERENCES assets(id),
    name VARCHAR(128) NOT NULL,
    unit VARCHAR(32) NOT NULL,
    last_value DOUBLE PRECISION NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE meter_readings (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    meter_id UUID NOT NULL REFERENCES meters(id),
    value DOUBLE PRECISION NOT NULL,
    read_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_meter_readings_meter_at ON meter_readings(tenant_id, meter_id, read_at DESC);

-- ISO 14224 Failure Taxonomy (per-tenant catalog)
CREATE TABLE failure_taxonomy (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    category VARCHAR(32) NOT NULL CHECK (category IN ('MODE', 'CAUSE', 'MECHANISM', 'REMEDY')),
    code VARCHAR(32) NOT NULL,
    name VARCHAR(255) NOT NULL,
    UNIQUE (tenant_id, category, code)
);

-- Expand F0 work_orders table
ALTER TABLE work_orders
    ADD COLUMN tenant_id UUID NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001' REFERENCES tenants(id),
    ADD COLUMN number VARCHAR(32) NOT NULL DEFAULT 'WO-LEGACY',
    ADD COLUMN type VARCHAR(32) NOT NULL DEFAULT 'CORRECTIVE' CHECK (type IN ('CORRECTIVE', 'PREVENTIVE', 'INSPECTION')),
    ADD COLUMN hold_reason VARCHAR(32) CHECK (hold_reason IS NULL OR hold_reason IN ('PARTS', 'ACCESS')),
    ADD COLUMN requested_by VARCHAR(128),
    ADD COLUMN assigned_to VARCHAR(128),
    ADD COLUMN due_at TIMESTAMPTZ,
    ADD COLUMN started_at TIMESTAMPTZ,
    ADD COLUMN completed_at TIMESTAMPTZ,
    ADD COLUMN closed_at TIMESTAMPTZ,
    ADD COLUMN failure_mode_id UUID REFERENCES failure_taxonomy(id),
    ADD COLUMN cause_id UUID REFERENCES failure_taxonomy(id),
    ADD COLUMN mechanism_id UUID REFERENCES failure_taxonomy(id),
    ADD COLUMN remedy_id UUID REFERENCES failure_taxonomy(id),
    ADD COLUMN downtime_min INTEGER NOT NULL DEFAULT 0 CHECK (downtime_min >= 0),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE INDEX idx_work_orders_tenant_status ON work_orders(tenant_id, status);
CREATE INDEX idx_work_orders_tenant_asset ON work_orders(tenant_id, asset_id);

-- Append-only work order transition events
CREATE TABLE work_order_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    work_order_id UUID NOT NULL REFERENCES work_orders(id),
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    actor VARCHAR(128) NOT NULL,
    at TIMESTAMPTZ NOT NULL DEFAULT now(),
    note TEXT
);
CREATE INDEX idx_wo_events_wo ON work_order_events(tenant_id, work_order_id, at);

-- Work order checklist tasks
CREATE TABLE work_order_tasks (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    work_order_id UUID NOT NULL REFERENCES work_orders(id),
    seq INTEGER NOT NULL,
    description VARCHAR(500) NOT NULL,
    done BOOLEAN NOT NULL DEFAULT FALSE,
    done_by VARCHAR(128),
    done_at TIMESTAMPTZ
);

-- Preventive Maintenance Plans & Idempotent Occurrences
CREATE TABLE pm_plans (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    asset_id UUID NOT NULL REFERENCES assets(id),
    name VARCHAR(255) NOT NULL,
    trigger_type VARCHAR(16) NOT NULL CHECK (trigger_type IN ('CALENDAR', 'METER')),
    rrule VARCHAR(255),
    meter_id UUID REFERENCES meters(id),
    every_units DOUBLE PRECISION,
    last_triggered_reading DOUBLE PRECISION DEFAULT 0,
    lead_days INTEGER NOT NULL DEFAULT 7 CHECK (lead_days >= 0),
    task_template JSONB NOT NULL DEFAULT '[]'::jsonb,
    next_due_at TIMESTAMPTZ,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_pm_plans_tenant_active ON pm_plans(tenant_id, active, next_due_at);

CREATE TABLE pm_occurrences (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    pm_plan_id UUID NOT NULL REFERENCES pm_plans(id),
    due_key VARCHAR(64) NOT NULL,
    work_order_id UUID NOT NULL REFERENCES work_orders(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (pm_plan_id, due_key)
);

-- Spare-Parts Inventory & Immutable Ledger
CREATE TABLE parts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    sku VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    unit VARCHAR(32) NOT NULL DEFAULT 'EA',
    reorder_point INTEGER NOT NULL DEFAULT 0 CHECK (reorder_point >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, sku)
);

CREATE TABLE stock_locations (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    name VARCHAR(128) NOT NULL,
    UNIQUE (tenant_id, name)
);

CREATE TABLE stock_levels (
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    part_id UUID NOT NULL REFERENCES parts(id),
    location_id UUID NOT NULL REFERENCES stock_locations(id),
    qty INTEGER NOT NULL DEFAULT 0 CHECK (qty >= 0),
    reserved INTEGER NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    PRIMARY KEY (part_id, location_id),
    CHECK (reserved <= qty)
);
CREATE INDEX idx_stock_levels_tenant ON stock_levels(tenant_id, part_id);

CREATE TABLE stock_movements (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    part_id UUID NOT NULL REFERENCES parts(id),
    location_id UUID NOT NULL REFERENCES stock_locations(id),
    qty INTEGER NOT NULL,
    reason VARCHAR(16) NOT NULL CHECK (reason IN ('RECEIPT', 'ISSUE', 'ADJUST', 'RESERVE', 'RELEASE')),
    work_order_id UUID REFERENCES work_orders(id),
    actor VARCHAR(128) NOT NULL,
    at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_stock_movements_part ON stock_movements(tenant_id, part_id, at DESC);
