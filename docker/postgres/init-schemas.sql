CREATE SCHEMA IF NOT EXISTS client_profile;
CREATE SCHEMA IF NOT EXISTS deals;
CREATE SCHEMA IF NOT EXISTS audit;

-- Dedicated least-privilege users per microservice
CREATE USER profile_user WITH PASSWORD 'Pr0f1le_Usr2026!';
GRANT ALL PRIVILEGES ON SCHEMA client_profile TO profile_user;
ALTER ROLE profile_user SET search_path TO client_profile, public;

CREATE USER deals_user WITH PASSWORD 'D3als_Usr2026!';
GRANT ALL PRIVILEGES ON SCHEMA deals TO deals_user;
ALTER ROLE deals_user SET search_path TO deals, public;

-- Grant read-only access on client_profile & deals to reporting service user
CREATE USER reporting_user WITH PASSWORD 'R3p0rt_Read2026!';
GRANT USAGE ON SCHEMA client_profile, deals TO reporting_user;
ALTER DEFAULT PRIVILEGES IN SCHEMA client_profile GRANT SELECT ON TABLES TO reporting_user;
ALTER DEFAULT PRIVILEGES IN SCHEMA deals GRANT SELECT ON TABLES TO reporting_user;
-- Crucial in PostgreSQL: default privileges must also target the roles that actually create tables (Liquibase users)
ALTER DEFAULT PRIVILEGES FOR ROLE profile_user IN SCHEMA client_profile GRANT SELECT ON TABLES TO reporting_user;
ALTER DEFAULT PRIVILEGES FOR ROLE deals_user IN SCHEMA deals GRANT SELECT ON TABLES TO reporting_user;

CREATE USER audit_user WITH PASSWORD 'Aud1t_Usr2026!';
GRANT ALL PRIVILEGES ON SCHEMA audit TO audit_user;
ALTER ROLE audit_user SET search_path TO audit, public;
