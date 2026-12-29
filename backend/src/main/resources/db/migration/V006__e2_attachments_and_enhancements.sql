-- E2: Work order attachments metadata with strict tenant S3 prefix & forced RLS
CREATE TABLE work_order_attachments (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    work_order_id UUID NOT NULL REFERENCES work_orders(id),
    file_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(128) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0 AND size_bytes <= 10485760),
    s3_key VARCHAR(512) NOT NULL,
    uploaded_by VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_wo_attachments_wo ON work_order_attachments(tenant_id, work_order_id, created_at DESC);

GRANT SELECT, INSERT, UPDATE, DELETE ON work_order_attachments TO g1_app;

ALTER TABLE work_order_attachments ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_attachments FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_work_order_attachments ON work_order_attachments
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());
