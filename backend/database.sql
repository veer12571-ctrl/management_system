-- ============================================================
-- MNP Management System - clean MySQL 8 initialization script
-- New installations: mysql -u root -p < backend/database.sql
-- Existing installations: run backend/migrations/001_upgrade.sql instead
-- (this file uses CREATE TABLE IF NOT EXISTS and never drops existing data).
-- Managed cloud/TiDB Cloud Starter: use backend/database.cloud.sql instead.
-- ============================================================

CREATE DATABASE IF NOT EXISTS mnp_system
    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE mnp_system;

CREATE TABLE IF NOT EXISTS users (
    id INT AUTO_INCREMENT PRIMARY KEY,
    full_name VARCHAR(100) NOT NULL,
    email VARCHAR(255) NOT NULL UNIQUE,
    mobile VARCHAR(15) NOT NULL,
    password VARCHAR(255) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_users_email (email),
    INDEX idx_users_mobile (mobile)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mnp_requests (
    id INT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(32) NOT NULL UNIQUE,
    user_id INT NOT NULL,
    mobile VARCHAR(15) NOT NULL,
    current_network VARCHAR(50) NOT NULL,
    new_network VARCHAR(50) NOT NULL,
    upc_code VARCHAR(30) NOT NULL,
    notes VARCHAR(1000) NULL,
    status ENUM('Pending','Approved','Rejected','Completed','Cancelled') NOT NULL DEFAULT 'Pending',
    submitted_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_mnp_requests_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    INDEX idx_requests_user_status (user_id, status),
    INDEX idx_requests_status_submitted (status, submitted_at),
    INDEX idx_requests_mobile (mobile)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS admin (
    id INT AUTO_INCREMENT PRIMARY KEY,
    full_name VARCHAR(100) NOT NULL,
    username VARCHAR(50) NOT NULL UNIQUE,
    password VARCHAR(255) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_sessions (
    token_hash CHAR(64) NOT NULL PRIMARY KEY,
    user_id INT NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_user_sessions_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_user_sessions_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS admin_sessions (
    token_hash CHAR(64) NOT NULL PRIMARY KEY,
    admin_id INT NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_admin_sessions_admin FOREIGN KEY (admin_id) REFERENCES admin(id) ON DELETE CASCADE,
    INDEX idx_admin_sessions_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS request_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(32) NOT NULL,
    status VARCHAR(20) NOT NULL,
    changed_by VARCHAR(80) NULL,
    note VARCHAR(255) NULL,
    changed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_history_request (request_id, changed_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ------------------------------------------------------------
-- Demo records (INSERT IGNORE: existing rows are never changed).
-- PBKDF2 hashes below correspond to User@1234 and Admin@1234.
-- ------------------------------------------------------------
INSERT IGNORE INTO users (full_name, email, mobile, password) VALUES
('John Doe', 'john@example.com', '0712345678',
 'pbkdf2$150000$sQo6rvr6aCwhfdyYmbuk1g==$HjyBEsitJEJd9s5hJVT13vp1gQJGRjtKgzdwoFQnfmM=');

INSERT IGNORE INTO mnp_requests
    (request_id, user_id, mobile, current_network, new_network, upc_code, notes, status)
SELECT 'MNP-1001', u.id, '0712345678', 'Network A', 'Network B', 'MNP123456789',
       'Port as soon as possible', 'Pending'
FROM users u WHERE u.email = 'john@example.com';

INSERT IGNORE INTO mnp_requests
    (request_id, user_id, mobile, current_network, new_network, upc_code, notes, status)
SELECT 'MNP-1002', u.id, '0798765432', 'Network B', 'Network C', 'MNP987654321',
       NULL, 'Completed'
FROM users u WHERE u.email = 'john@example.com';

INSERT IGNORE INTO admin (full_name, username, password) VALUES
('System Admin', 'admin',
 'pbkdf2$150000$dmoMLc/8K4FQeHjzZIJAxg==$7yUUpRzIPra8W5ZQXSCJWn/TpTyLe/vqJCCTayxwJG8=');
