--liquibase formatted sql

--changeset corpbank:002-create-deals-api-idempotency
CREATE TABLE IF NOT EXISTS api_idempotency (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    request_hash VARCHAR(64) NOT NULL,
    response_deal_id UUID NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_api_idempotency_expires_at
    ON api_idempotency (expires_at);
