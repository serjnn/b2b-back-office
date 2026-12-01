--liquibase formatted sql

--changeset corpbank:001-create-verification-audit-table
CREATE TABLE IF NOT EXISTS verification_audit (
    audit_id UUID PRIMARY KEY,
    deal_id UUID NOT NULL,
    inn_hash VARCHAR(64) NOT NULL,
    verification_cycle_id INTEGER NOT NULL,
    source_system VARCHAR(32) NOT NULL,
    response_status VARCHAR(32) NOT NULL,
    execution_time_ms BIGINT NOT NULL,
    details VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_verification_audit_deal_cycle
    ON verification_audit (deal_id, verification_cycle_id, created_at ASC);
