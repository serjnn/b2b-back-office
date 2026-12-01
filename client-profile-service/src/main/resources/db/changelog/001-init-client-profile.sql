--liquibase formatted sql

--changeset corpbank:001-create-client-profile-tables
CREATE TABLE IF NOT EXISTS holdings (
    holding_id UUID PRIMARY KEY,
    holding_name VARCHAR(255) NOT NULL,
    head_company_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS clients (
    client_id UUID PRIMARY KEY,
    entity_type VARCHAR(32) NOT NULL,
    inn VARCHAR(12) NOT NULL,
    ogrn VARCHAR(15) NOT NULL,
    okved_main VARCHAR(32) NOT NULL,
    segment VARCHAR(64) NOT NULL,
    risk_level VARCHAR(32) NOT NULL,
    mdm_synced_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_clients_inn UNIQUE (inn)
);

CREATE TABLE IF NOT EXISTS legal_entities (
    client_id UUID PRIMARY KEY,
    full_name VARCHAR(500) NOT NULL,
    short_name VARCHAR(255) NOT NULL,
    kpp VARCHAR(9) NOT NULL,
    holding_id UUID,
    CONSTRAINT fk_legal_entities_client FOREIGN KEY (client_id) REFERENCES clients (client_id),
    CONSTRAINT fk_legal_entities_holding FOREIGN KEY (holding_id) REFERENCES holdings (holding_id)
);

CREATE TABLE IF NOT EXISTS individual_entrepreneurs (
    client_id UUID PRIMARY KEY,
    last_name VARCHAR(120) NOT NULL,
    first_name VARCHAR(120) NOT NULL,
    middle_name VARCHAR(120),
    birth_date DATE NOT NULL,
    CONSTRAINT fk_ie_client FOREIGN KEY (client_id) REFERENCES clients (client_id)
);

CREATE TABLE IF NOT EXISTS manager_assignments (
    assignment_id UUID PRIMARY KEY,
    client_id UUID NOT NULL,
    manager_tab_number VARCHAR(64) NOT NULL,
    department_code VARCHAR(64) NOT NULL,
    is_active BOOLEAN NOT NULL,
    assigned_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_manager_assignments_client FOREIGN KEY (client_id) REFERENCES clients (client_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_manager_per_client
    ON manager_assignments (client_id)
    WHERE is_active = true;

CREATE INDEX IF NOT EXISTS idx_clients_created_id
    ON clients (created_at DESC, client_id DESC);

CREATE INDEX IF NOT EXISTS idx_clients_segment
    ON clients (segment);

CREATE INDEX IF NOT EXISTS idx_manager_assignments_tab_active
    ON manager_assignments (manager_tab_number, is_active);
