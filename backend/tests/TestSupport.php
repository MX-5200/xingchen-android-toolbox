<?php
declare(strict_types=1);
require_once dirname(__DIR__).'/src/Api.php';

function test_assert(bool $condition, string $message = 'Assertion failed'): void { if (!$condition) throw new RuntimeException($message); }
function test_problem(string $code, callable $work, ?int $status = null): ApiProblem {
    try { $work(); } catch (ApiProblem $error) { test_assert($error->error === $code, 'Expected '.$code.', got '.$error->error); if ($status !== null) test_assert($error->status === $status, 'Wrong HTTP status'); return $error; }
    throw new RuntimeException('Expected '.$code.' was not raised');
}
function test_connect(): PDO {
    $dsn = getenv('XINGCHEN_TEST_DSN');
    if (!$dsn) return new PDO('sqlite::memory:', null, null, [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC]);
    if (!str_starts_with($dsn, 'mysql:')) throw new RuntimeException('Integration DSN must use mysql');
    $db = new PDO($dsn, getenv('XINGCHEN_TEST_USER') ?: '', getenv('XINGCHEN_TEST_PASSWORD') ?: '', [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC, PDO::ATTR_EMULATE_PREPARES => false]);
    $name = (string)$db->query('SELECT DATABASE()')->fetchColumn();
    if (!preg_match('/^xingchen_backend_test_[a-z0-9_]+$/D', $name)) throw new RuntimeException('Refusing non-test database name');
    $db->exec("SET time_zone = '+00:00'");
    return $db;
}
function test_initialize(PDO $db): void {
    if ($db->getAttribute(PDO::ATTR_DRIVER_NAME) === 'mysql') {
        $tables = $db->query('SHOW TABLES')->fetchAll(PDO::FETCH_COLUMN);
        if ($tables === []) {
            foreach (['001_initial.sql', '002_security_transactions.sql'] as $migration) {
                $sql = preg_replace('/^\s*--[^\r\n]*$/m', '', (string)file_get_contents(dirname(__DIR__).'/migrations/'.$migration)) ?? '';
                foreach (explode(';', $sql) as $statement) if (trim($statement) !== '') $db->exec($statement);
            }
            $db->exec('CREATE TABLE xingchen_test_marker(id INT PRIMARY KEY, marker VARCHAR(80) NOT NULL) ENGINE=InnoDB');
            $db->exec("INSERT INTO xingchen_test_marker VALUES(1,'xingchen-security-tests-only')");
        } else {
            if (!in_array('xingchen_test_marker', $tables, true) || $db->query('SELECT marker FROM xingchen_test_marker WHERE id=1')->fetchColumn() !== 'xingchen-security-tests-only') throw new RuntimeException('Refusing database without test marker');
        }
        return;
    }
    $db->exec(<<<'SQL'
CREATE TABLE users(id TEXT PRIMARY KEY,email TEXT NOT NULL,email_normalized TEXT UNIQUE NOT NULL,role TEXT NOT NULL,status TEXT NOT NULL,consent_version TEXT NOT NULL,consent_at TEXT NOT NULL,created_at TEXT NOT NULL,last_login_at TEXT);
CREATE TABLE email_codes(email_normalized TEXT NOT NULL,purpose TEXT NOT NULL,code_hash TEXT NOT NULL,attempts INTEGER NOT NULL,expires_at TEXT NOT NULL,created_at TEXT NOT NULL,request_ip TEXT NOT NULL,device_id TEXT NOT NULL,delivery_id TEXT NOT NULL,PRIMARY KEY(email_normalized,purpose));
CREATE TABLE sessions(token_hash TEXT PRIMARY KEY,user_id TEXT NOT NULL,device_id TEXT NOT NULL,request_ip TEXT NOT NULL,user_agent TEXT NOT NULL,created_at TEXT NOT NULL,expires_at TEXT NOT NULL);
CREATE TABLE auth_events(id INTEGER PRIMARY KEY AUTOINCREMENT,user_id TEXT,email_hash TEXT NOT NULL,action TEXT NOT NULL,outcome TEXT NOT NULL,request_ip TEXT NOT NULL,device_id TEXT NOT NULL,user_agent TEXT NOT NULL,app_version TEXT NOT NULL,android_api INTEGER,created_at TEXT NOT NULL);
CREATE TABLE bans(id INTEGER PRIMARY KEY AUTOINCREMENT,subject_type TEXT NOT NULL,subject_value TEXT NOT NULL,reason TEXT NOT NULL,created_by TEXT NOT NULL,created_by_role TEXT NOT NULL,created_at TEXT NOT NULL,expires_at TEXT,revoked_at TEXT);
CREATE TABLE announcements(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,body TEXT NOT NULL,status TEXT NOT NULL,pinned INTEGER NOT NULL,starts_at TEXT,ends_at TEXT,created_by TEXT NOT NULL,created_at TEXT NOT NULL,updated_at TEXT NOT NULL);
CREATE TABLE feedback(id INTEGER PRIMARY KEY AUTOINCREMENT,user_id TEXT NOT NULL,category TEXT NOT NULL,message TEXT NOT NULL,app_version TEXT NOT NULL,status TEXT NOT NULL,admin_reply TEXT,handled_by TEXT,created_at TEXT NOT NULL,updated_at TEXT NOT NULL);
CREATE TABLE daily_stats(stat_date TEXT NOT NULL,event_name TEXT NOT NULL,app_version TEXT NOT NULL,event_count INTEGER NOT NULL,PRIMARY KEY(stat_date,event_name,app_version));
CREATE TABLE app_settings(setting_key TEXT PRIMARY KEY,setting_value TEXT NOT NULL,updated_by TEXT NOT NULL,updated_at TEXT NOT NULL);
CREATE TABLE security_locks(lock_key TEXT PRIMARY KEY,touched_at TEXT NOT NULL);
CREATE TABLE rate_limit_events(id INTEGER PRIMARY KEY AUTOINCREMENT,bucket_key TEXT NOT NULL,created_at TEXT NOT NULL);
CREATE INDEX idx_rate_bucket_created ON rate_limit_events(bucket_key,created_at);
CREATE TABLE admin_audit_events(id INTEGER PRIMARY KEY AUTOINCREMENT,actor_id TEXT NOT NULL,action TEXT NOT NULL,target_type TEXT NOT NULL,target_id TEXT NOT NULL,outcome TEXT NOT NULL,details TEXT NOT NULL,request_ip TEXT NOT NULL,device_id TEXT NOT NULL,created_at TEXT NOT NULL);
SQL);
}
function test_reset(): void {
    foreach (['sessions', 'email_codes', 'auth_events', 'bans', 'announcements', 'feedback', 'daily_stats', 'app_settings', 'rate_limit_events', 'security_locks', 'admin_audit_events', 'users'] as $table) api_db()->exec('DELETE FROM '.$table);
    test_context();
}
function test_context(): void {
    global $CONFIG;
    $CONFIG = require dirname(__DIR__).'/config.example.php';
    $CONFIG['initial_developer_email'] = 'owner@example.invalid'; $CONFIG['registration_enabled'] = true;
    $CONFIG['mail']['transport'] = 'disabled';
    $_SERVER = ['REMOTE_ADDR' => '198.51.100.23', 'REQUEST_METHOD' => 'POST', 'HTTP_X_XINGCHEN_DEVICE' => '01234567-89ab-4cde-8fab-0123456789ab', 'HTTP_X_XINGCHEN_APP_VERSION' => 'test-1', 'HTTP_X_XINGCHEN_ANDROID_API' => '35', 'HTTP_USER_AGENT' => 'Xingchen-security-test'];
}
function test_count(string $table): int { return (int)api_db()->query('SELECT COUNT(*) FROM '.$table)->fetchColumn(); }
function test_user(string $role = 'user', ?string $email = null): array {
    $user = ['id' => api_uuid(), 'role' => $role, 'email' => $email ?? (api_uuid().'@example.invalid'), 'status' => 'active'];
    api_db()->prepare('INSERT INTO users(id,email,email_normalized,role,status,consent_version,consent_at,created_at) VALUES(?,?,?,?,?,?,?,?)')->execute([$user['id'], $user['email'], $user['email'], $role, 'active', api_config()['privacy_version'], api_now(), api_now()]);
    return $user;
}
function test_token(array $user): string {
    $token = api_transaction(fn() => api_issue_session($user['id'])); $_SERVER['HTTP_AUTHORIZATION'] = 'Bearer '.$token; return $token;
}
function test_code(string $email, string $purpose = 'login', string $code = '123456'): void {
    api_db()->prepare('DELETE FROM email_codes WHERE email_normalized=? AND purpose=?')->execute([$email, $purpose]);
    api_db()->prepare('INSERT INTO email_codes(email_normalized,purpose,code_hash,attempts,expires_at,created_at,request_ip,device_id,delivery_id) VALUES(?,?,?,0,?,?,?,?,?)')
        ->execute([$email, $purpose, password_hash($code, PASSWORD_DEFAULT), api_after(600), api_now(), api_ip(), api_device_id(), api_uuid()]);
}
function test_body(string $email, string $code = '123456'): array { return ['email' => $email, 'code' => $code, 'privacy_version' => api_config()['privacy_version']]; }
function test_raw_ban(array $creator, string $type, string $subject, ?string $expires = null): string {
    api_db()->prepare('INSERT INTO bans(subject_type,subject_value,reason,created_by,created_by_role,created_at,expires_at) VALUES(?,?,?,?,?,?,?)')->execute([$type, $subject, 'Test reason', $creator['id'], $creator['role'], api_now(), $expires]);
    return api_db()->lastInsertId();
}
function test_failure_trigger(string $table): void {
    api_db()->exec('DROP TRIGGER IF EXISTS xingchen_test_failure');
    api_db()->exec(api_mysql() ? "CREATE TRIGGER xingchen_test_failure BEFORE INSERT ON {$table} FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Intentional test failure'" : "CREATE TRIGGER xingchen_test_failure BEFORE INSERT ON {$table} BEGIN SELECT RAISE(ABORT,'Intentional test failure'); END");
}
function test_drop_trigger(): void { api_db()->exec('DROP TRIGGER IF EXISTS xingchen_test_failure'); }
