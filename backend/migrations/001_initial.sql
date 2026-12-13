CREATE TABLE users (
  id CHAR(36) NOT NULL PRIMARY KEY,
  email VARCHAR(254) NOT NULL,
  email_normalized VARCHAR(254) NOT NULL UNIQUE,
  role ENUM('user','admin','developer') NOT NULL DEFAULT 'user',
  status ENUM('active','disabled') NOT NULL DEFAULT 'active',
  consent_version VARCHAR(40) NOT NULL,
  consent_at DATETIME NOT NULL,
  created_at DATETIME NOT NULL,
  last_login_at DATETIME NULL,
  INDEX idx_users_status_role (status, role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE email_codes (
  email_normalized VARCHAR(254) NOT NULL,
  purpose ENUM('register','login') NOT NULL,
  code_hash VARCHAR(255) NOT NULL,
  attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
  expires_at DATETIME NOT NULL,
  created_at DATETIME NOT NULL,
  request_ip VARCHAR(45) NOT NULL,
  device_id CHAR(36) NOT NULL,
  PRIMARY KEY (email_normalized, purpose),
  INDEX idx_email_codes_expiry (expires_at),
  INDEX idx_email_codes_ip_created (request_ip, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sessions (
  token_hash CHAR(64) NOT NULL PRIMARY KEY,
  user_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  request_ip VARCHAR(45) NOT NULL,
  user_agent VARCHAR(400) NOT NULL,
  created_at DATETIME NOT NULL,
  expires_at DATETIME NOT NULL,
  INDEX idx_sessions_user (user_id),
  INDEX idx_sessions_expiry (expires_at),
  CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE auth_events (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id CHAR(36) NULL,
  email_hash CHAR(64) NOT NULL,
  action VARCHAR(32) NOT NULL,
  request_ip VARCHAR(45) NOT NULL,
  device_id CHAR(36) NOT NULL,
  user_agent VARCHAR(400) NOT NULL,
  app_version VARCHAR(40) NOT NULL,
  android_api SMALLINT UNSIGNED NULL,
  created_at DATETIME NOT NULL,
  INDEX idx_auth_events_created (created_at),
  INDEX idx_auth_events_user_created (user_id, created_at),
  INDEX idx_auth_events_ip_created (request_ip, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE bans (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  subject_type ENUM('account','ip','device') NOT NULL,
  subject_value VARCHAR(254) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  created_by CHAR(36) NOT NULL,
  created_at DATETIME NOT NULL,
  expires_at DATETIME NULL,
  revoked_at DATETIME NULL,
  INDEX idx_bans_subject (subject_type, subject_value, revoked_at, expires_at),
  INDEX idx_bans_created_by (created_by),
  CONSTRAINT fk_bans_creator FOREIGN KEY (created_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE announcements (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  title VARCHAR(160) NOT NULL,
  body TEXT NOT NULL,
  status ENUM('draft','published','archived') NOT NULL DEFAULT 'draft',
  pinned TINYINT(1) NOT NULL DEFAULT 0,
  starts_at DATETIME NULL,
  ends_at DATETIME NULL,
  created_by CHAR(36) NOT NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  INDEX idx_announcements_visible (status, starts_at, ends_at, pinned, updated_at),
  CONSTRAINT fk_announcements_creator FOREIGN KEY (created_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE feedback (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id CHAR(36) NOT NULL,
  category ENUM('bug','suggestion','other') NOT NULL,
  message VARCHAR(4000) NOT NULL,
  app_version VARCHAR(40) NOT NULL,
  status ENUM('new','reviewing','replied','closed') NOT NULL DEFAULT 'new',
  admin_reply VARCHAR(4000) NULL,
  handled_by CHAR(36) NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  INDEX idx_feedback_status_created (status, created_at),
  INDEX idx_feedback_user_created (user_id, created_at),
  CONSTRAINT fk_feedback_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_feedback_handler FOREIGN KEY (handled_by) REFERENCES users(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Aggregates only; no event-level user/device/IP history is retained here.
CREATE TABLE daily_stats (
  stat_date DATE NOT NULL,
  event_name VARCHAR(40) NOT NULL,
  app_version VARCHAR(40) NOT NULL,
  event_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (stat_date, event_name, app_version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE app_settings (
  setting_key VARCHAR(80) NOT NULL PRIMARY KEY,
  setting_value TEXT NOT NULL,
  updated_by CHAR(36) NOT NULL,
  updated_at DATETIME NOT NULL,
  CONSTRAINT fk_settings_editor FOREIGN KEY (updated_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
