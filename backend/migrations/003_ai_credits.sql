-- Apply once after 001_initial.sql and 002_security_transactions.sql (MySQL 8 / MariaDB, InnoDB).
-- Prices are INTEGER CREDITS PER REQUEST, independent of provider token accounting.
-- No provider keys, prompt text or generated responses are stored in these tables.
CREATE TABLE ai_models (
  id CHAR(36) NOT NULL PRIMARY KEY,
  name VARCHAR(80) NOT NULL,
  protocol ENUM('openai_chat','openai_responses','anthropic','gemini') NOT NULL,
  base_url VARCHAR(1000) NOT NULL,
  provider_model VARCHAR(128) NOT NULL,
  secret_alias VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  price_credits INT UNSIGNED NOT NULL,
  max_output_tokens SMALLINT UNSIGNED NOT NULL DEFAULT 1024,
  enabled TINYINT(1) NOT NULL DEFAULT 0,
  revision INT UNSIGNED NOT NULL DEFAULT 1,
  created_by CHAR(36) NOT NULL,
  updated_by CHAR(36) NOT NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  retired_at DATETIME NULL,
  INDEX idx_ai_models_visible (enabled, retired_at),
  CONSTRAINT chk_ai_model_price CHECK (price_credits <= 1000000),
  CONSTRAINT chk_ai_model_output CHECK (max_output_tokens BETWEEN 1 AND 4096),
  CONSTRAINT fk_ai_models_creator FOREIGN KEY (created_by) REFERENCES users(id),
  CONSTRAINT fk_ai_models_editor FOREIGN KEY (updated_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE ai_settings (
  id TINYINT UNSIGNED NOT NULL PRIMARY KEY,
  daily_checkin_reward INT UNSIGNED NOT NULL DEFAULT 10,
  default_model_id CHAR(36) NULL,
  updated_by CHAR(36) NULL,
  updated_at DATETIME NOT NULL,
  CONSTRAINT chk_ai_settings_singleton CHECK (id = 1),
  CONSTRAINT chk_ai_checkin_reward CHECK (daily_checkin_reward <= 1000000),
  CONSTRAINT fk_ai_settings_model FOREIGN KEY (default_model_id) REFERENCES ai_models(id),
  CONSTRAINT fk_ai_settings_editor FOREIGN KEY (updated_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO ai_settings(id,daily_checkin_reward,updated_at) VALUES(1,10,UTC_TIMESTAMP());

-- reserved_credits makes refunds safe even when rewards/adjustments arrive while requests run.
-- Every wallet mutation locks this row before request/checkin/ledger rows.
CREATE TABLE ai_credit_wallets (
  user_id CHAR(36) NOT NULL PRIMARY KEY,
  balance BIGINT UNSIGNED NOT NULL DEFAULT 0,
  reserved_credits BIGINT UNSIGNED NOT NULL DEFAULT 0,
  updated_at DATETIME NOT NULL,
  CONSTRAINT chk_ai_wallet_limit CHECK (balance + reserved_credits <= 1000000000),
  CONSTRAINT fk_ai_wallet_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE ai_daily_checkins (
  user_id CHAR(36) NOT NULL,
  checkin_date DATE NOT NULL,
  reward_credits INT UNSIGNED NOT NULL,
  created_at DATETIME NOT NULL,
  PRIMARY KEY (user_id, checkin_date),
  CONSTRAINT fk_ai_checkin_wallet FOREIGN KEY (user_id) REFERENCES ai_credit_wallets(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE ai_requests (
  user_id CHAR(36) NOT NULL,
  request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  model_id CHAR(36) NOT NULL,
  model_revision INT UNSIGNED NOT NULL,
  input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  price_credits INT UNSIGNED NOT NULL,
  status ENUM('reserved','running','succeeded','refunded') NOT NULL,
  claim_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  failure_code VARCHAR(32) NULL,
  created_at DATETIME NOT NULL,
  lease_expires_at DATETIME NOT NULL,
  finished_at DATETIME NULL,
  PRIMARY KEY (user_id, request_id),
  INDEX idx_ai_requests_expired (status, lease_expires_at),
  INDEX idx_ai_requests_model (model_id, created_at),
  CONSTRAINT fk_ai_request_wallet FOREIGN KEY (user_id) REFERENCES ai_credit_wallets(user_id),
  CONSTRAINT fk_ai_request_model FOREIGN KEY (model_id) REFERENCES ai_models(id),
  CONSTRAINT chk_ai_request_price CHECK (price_credits <= 1000000)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE ai_credit_ledger (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id CHAR(36) NOT NULL,
  kind ENUM('checkin','reserve','refund','adjustment') NOT NULL,
  operation_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  delta BIGINT NOT NULL,
  balance_after BIGINT UNSIGNED NOT NULL,
  actor_id CHAR(36) NULL,
  reason VARCHAR(500) NULL,
  created_at DATETIME NOT NULL,
  UNIQUE KEY uq_ai_ledger_operation (user_id, kind, operation_id),
  INDEX idx_ai_ledger_user_id (user_id, id),
  CONSTRAINT chk_ai_ledger_balance CHECK (balance_after <= 1000000000),
  CONSTRAINT chk_ai_ledger_delta CHECK ((kind IN ('checkin','refund') AND delta >= 0) OR (kind = 'reserve' AND delta <= 0) OR (kind = 'adjustment' AND delta <> 0)),
  CONSTRAINT fk_ai_ledger_wallet FOREIGN KEY (user_id) REFERENCES ai_credit_wallets(user_id),
  CONSTRAINT fk_ai_ledger_actor FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Defense in depth: runtime code only INSERTs ledger entries. These triggers also reject accidental
-- UPDATE/DELETE statements. Use separate migration and runtime DB users; do not grant runtime DDL.
CREATE TRIGGER ai_credit_ledger_immutable_update BEFORE UPDATE ON ai_credit_ledger FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AI credit ledger is append only';
CREATE TRIGGER ai_credit_ledger_immutable_delete BEFORE DELETE ON ai_credit_ledger FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'AI credit ledger is append only';
