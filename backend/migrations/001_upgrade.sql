-- ============================================================
-- MNP Management System - non-destructive upgrade for existing databases
-- Usage: mysql -u root -p < backend/migrations/001_upgrade.sql
-- Safe to run more than once. Does not delete or overwrite user data.
-- Adds: Cancelled status, updated_at, session tables, request history, indexes.
-- ============================================================

USE mnp_system;

DROP PROCEDURE IF EXISTS mnp_add_column;
DROP PROCEDURE IF EXISTS mnp_modify_column;
DROP PROCEDURE IF EXISTS mnp_add_index;

DELIMITER //

CREATE PROCEDURE mnp_add_column(IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_definition VARCHAR(255))
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_column) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END//

CREATE PROCEDURE mnp_modify_column(IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_definition VARCHAR(255))
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_column) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` MODIFY COLUMN `', p_column, '` ', p_definition);
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END//

CREATE PROCEDURE mnp_add_index(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_columns VARCHAR(255))
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics
                   WHERE table_schema = DATABASE() AND table_name = p_table AND index_name = p_index) THEN
        SET @ddl = CONCAT('CREATE INDEX `', p_index, '` ON `', p_table, '` (', p_columns, ')');
        PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
END//

DELIMITER ;

CALL mnp_modify_column('users', 'email', 'VARCHAR(255) NOT NULL');
CALL mnp_modify_column('mnp_requests', 'request_id', 'VARCHAR(32) NOT NULL');
CALL mnp_modify_column('mnp_requests', 'status',
    "ENUM('Pending','Approved','Rejected','Completed','Cancelled') NOT NULL DEFAULT 'Pending'");
CALL mnp_add_column('mnp_requests', 'updated_at',
    'DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP');
CALL mnp_add_column('users', 'created_at', 'DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP');
CALL mnp_add_column('admin', 'created_at', 'DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP');

CALL mnp_add_index('users', 'idx_users_email', 'email');
CALL mnp_add_index('users', 'idx_users_mobile', 'mobile');
CALL mnp_add_index('mnp_requests', 'idx_requests_user_status', 'user_id, status');
CALL mnp_add_index('mnp_requests', 'idx_requests_status_submitted', 'status, submitted_at');
CALL mnp_add_index('mnp_requests', 'idx_requests_mobile', 'mobile');

DROP PROCEDURE IF EXISTS mnp_add_column;
DROP PROCEDURE IF EXISTS mnp_modify_column;
DROP PROCEDURE IF EXISTS mnp_add_index;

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

INSERT IGNORE INTO request_history (request_id, status, changed_by, note)
SELECT r.request_id, r.status, 'migration', 'Existing status imported by schema upgrade'
FROM mnp_requests r
WHERE NOT EXISTS (SELECT 1 FROM request_history h
                  WHERE h.request_id = CONVERT(r.request_id USING utf8mb4) COLLATE utf8mb4_unicode_ci);
