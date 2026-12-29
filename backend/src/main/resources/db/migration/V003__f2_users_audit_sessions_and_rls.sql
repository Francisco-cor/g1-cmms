-- F2: Users projection, append-only audit_log, Spring Session JDBC tables,
-- non-owner runtime role g1_app, and FORCED PostgreSQL Row-Level Security on 100% of tenant-scoped tables.

CREATE TABLE users (
    id VARCHAR(128) PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    display_name VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL CHECK (role IN ('ADMIN', 'PLANNER', 'TECHNICIAN', 'REQUESTER', 'VIEWER')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_users_tenant ON users(tenant_id);

CREATE TABLE audit_log (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    actor VARCHAR(128) NOT NULL,
    action VARCHAR(64) NOT NULL,
    entity VARCHAR(64) NOT NULL,
    entity_id VARCHAR(128) NOT NULL,
    at TIMESTAMPTZ NOT NULL DEFAULT now(),
    diff JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX idx_audit_log_tenant_at ON audit_log(tenant_id, at DESC);

-- Spring Session JDBC schema (PostgreSQL)
CREATE TABLE spring_session (
    primary_id CHAR(36) NOT NULL,
    session_id CHAR(36) NOT NULL,
    creation_time BIGINT NOT NULL,
    last_access_time BIGINT NOT NULL,
    max_inactive_interval INT NOT NULL,
    expiry_time BIGINT NOT NULL,
    principal_name VARCHAR(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36) NOT NULL,
    attribute_name VARCHAR(200) NOT NULL,
    attribute_bytes BYTEA NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session(primary_id) ON DELETE CASCADE
);

-- Ensure non-owner application role exists (idempotent for Testcontainers & fresh DBs)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'g1_app') THEN
        CREATE ROLE g1_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'g1_app_pass';
    END IF;
END $$;

GRANT USAGE ON SCHEMA public TO g1_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO g1_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO g1_app;

-- Helper function for tenant-scoped RLS policies: returns NULL when app.tenant_id is unset -> denies all rows
CREATE OR REPLACE FUNCTION g1_current_tenant() RETURNS UUID
LANGUAGE SQL STABLE AS $$
    SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid;
$$;
GRANT EXECUTE ON FUNCTION g1_current_tenant() TO g1_app;

-- Enable & FORCE Row-Level Security on EVERY table with a tenant_id column
DO $$
DECLARE
    tbl RECORD;
BEGIN
    FOR tbl IN
        SELECT DISTINCT table_name
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND column_name = 'tenant_id'
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', tbl.table_name);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', tbl.table_name);
        EXECUTE format('DROP POLICY IF EXISTS tenant_isolation_%I ON %I', tbl.table_name, tbl.table_name);
        EXECUTE format(
            'CREATE POLICY tenant_isolation_%I ON %I USING (tenant_id = g1_current_tenant()) WITH CHECK (tenant_id = g1_current_tenant())',
            tbl.table_name, tbl.table_name
        );
    END LOOP;
END $$;
