CREATE SCHEMA IF NOT EXISTS client_profile;
CREATE SCHEMA IF NOT EXISTS deals;

CREATE TABLE IF NOT EXISTS client_profile.clients (
    client_id UUID PRIMARY KEY,
    entity_type VARCHAR(32) NOT NULL,
    inn VARCHAR(12) NOT NULL,
    ogrn VARCHAR(15) NOT NULL,
    okved_main VARCHAR(32) NOT NULL,
    segment VARCHAR(64) NOT NULL,
    risk_level VARCHAR(32) NOT NULL,
    mdm_synced_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS client_profile.legal_entities (
    client_id UUID PRIMARY KEY,
    full_name VARCHAR(500) NOT NULL,
    short_name VARCHAR(255) NOT NULL,
    kpp VARCHAR(9) NOT NULL,
    holding_id UUID
);

CREATE TABLE IF NOT EXISTS client_profile.individual_entrepreneurs (
    client_id UUID PRIMARY KEY,
    last_name VARCHAR(120) NOT NULL,
    first_name VARCHAR(120) NOT NULL,
    middle_name VARCHAR(120),
    birth_date DATE NOT NULL
);

CREATE TABLE IF NOT EXISTS deals.deals (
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

CREATE TABLE IF NOT EXISTS deals.deal_status_history (
    history_id UUID PRIMARY KEY,
    deal_id UUID NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    changed_by VARCHAR(64) NOT NULL,
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    comment VARCHAR(1000)
);

CREATE USER reporting_user WITH PASSWORD 'R3p0rt_Read2026!';
GRANT USAGE ON SCHEMA client_profile, deals TO reporting_user;
GRANT SELECT ON ALL TABLES IN SCHEMA client_profile TO reporting_user;
GRANT SELECT ON ALL TABLES IN SCHEMA deals TO reporting_user;
