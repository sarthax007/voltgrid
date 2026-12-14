-- User Service Initial Schema
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS user_schema;

CREATE TABLE user_schema.users (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('DRIVER', 'OPERATOR', 'ADMIN')),
    username VARCHAR(100) NOT NULL UNIQUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Indexes
CREATE INDEX idx_users_email ON user_schema.users(email);
CREATE INDEX idx_users_username ON user_schema.users(username);
CREATE INDEX idx_users_role ON user_schema.users(role);