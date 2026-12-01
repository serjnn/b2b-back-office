--liquibase formatted sql

--changeset corpbank:001-create-deals-tables
CREATE TABLE IF NOT EXISTS deals (
    deal_id UUID PRIMARY KEY,
    client_id UUID NOT NULL,
    inn_hash VARCHAR(64) NOT NULL,
    product_type VARCHAR(32) NOT NULL,
    requested_amount NUMERIC(19, 2) NOT NULL,
    approved_amount NUMERIC(19, 2),
    currency VARCHAR(3) NOT NULL,
    term_months INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL,
    verification_cycle_id INTEGER NOT NULL DEFAULT 1,
    rejection_reason VARCHAR(1000),
    manager_tab_number VARCHAR(64) NOT NULL,
    analyst_tab_number VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS deal_status_history (
    history_id UUID PRIMARY KEY,
    deal_id UUID NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    changed_by VARCHAR(64) NOT NULL,
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    comment VARCHAR(1000),
    CONSTRAINT fk_deal_history_deal FOREIGN KEY (deal_id) REFERENCES deals (deal_id)
);

CREATE TABLE IF NOT EXISTS outbox_events (
    event_id UUID PRIMARY KEY,
    aggregate_id UUID NOT NULL,
    partition_key VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(16) NOT NULL,
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_deals_created_id
    ON deals (created_at DESC, deal_id DESC);

CREATE INDEX IF NOT EXISTS idx_deals_filters
    ON deals (status, product_type, manager_tab_number);

CREATE INDEX IF NOT EXISTS idx_deal_status_history_deal_time
    ON deal_status_history (deal_id, changed_at ASC);

CREATE INDEX IF NOT EXISTS idx_outbox_new_created
    ON outbox_events (created_at ASC)
    WHERE status = 'NEW';
