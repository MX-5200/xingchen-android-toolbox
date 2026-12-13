-- Apply once after 001_initial.sql. All tables must use InnoDB.
-- Legacy ban creator authority is unknown, so legacy rows default to developer-only revocation.
ALTER TABLE email_codes ADD COLUMN delivery_id CHAR(36) NOT NULL DEFAULT '';
ALTER TABLE auth_events ADD COLUMN outcome VARCHAR(16) NOT NULL DEFAULT 'success' AFTER action;
ALTER TABLE bans ADD COLUMN created_by_role ENUM('admin','developer') NOT NULL DEFAULT 'developer' AFTER created_by;

CREATE TABLE security_locks (
  lock_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
  touched_at DATETIME NOT NULL,
  INDEX idx_security_locks_touched (touched_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Scope keys are SHA-256 hashes. No plaintext email/device/IP is stored in quota rows.
CREATE TABLE rate_limit_events (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  bucket_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at DATETIME NOT NULL,
  INDEX idx_rate_bucket_created (bucket_key, created_at),
  INDEX idx_rate_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Kept separately from login audit; every privileged mutation and denial has an explicit target.
CREATE TABLE admin_audit_events (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  actor_id CHAR(36) NOT NULL,
  action VARCHAR(40) NOT NULL,
  target_type VARCHAR(24) NOT NULL,
  target_id VARCHAR(80) NOT NULL,
  outcome ENUM('allowed','denied') NOT NULL,
  details TEXT NOT NULL,
  request_ip VARCHAR(45) NOT NULL,
  device_id CHAR(36) NOT NULL,
  created_at DATETIME NOT NULL,
  INDEX idx_admin_audit_created (created_at),
  INDEX idx_admin_audit_actor (actor_id, created_at),
  INDEX idx_admin_audit_target (target_type, target_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
