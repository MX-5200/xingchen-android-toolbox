<?php
declare(strict_types=1);
if (PHP_SAPI !== 'cli') { http_response_code(404); exit; }
require_once dirname(__DIR__).'/src/Core.php';
require_once dirname(__DIR__).'/src/Ai.php';
$configFile = dirname(__DIR__).'/config.php';
if (!is_file($configFile)) { fwrite(STDERR, "Missing backend/config.php\n"); exit(2); }
try {
    $CONFIG = require $configFile;
    $DB = new PDO($CONFIG['db']['dsn'], $CONFIG['db']['user'], $CONFIG['db']['password'], [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC, PDO::ATTR_EMULATE_PREPARES => false]);
    $DB->exec("SET time_zone = '+00:00'");
    for ($batch = 0; $batch < 10; ++$batch) {
        if (api_ai_reconcile_expired(100) < 100) break;
    }
    $days = api_retention_days(); $now = api_now(); $cutoff = api_after(-$days * 86400);
    foreach ([['email_codes', 'expires_at', $now], ['sessions', 'expires_at', $now], ['auth_events', 'created_at', $cutoff],
        ['admin_audit_events', 'created_at', $cutoff], ['rate_limit_events', 'created_at', api_after(-86400)],
        ['security_locks', 'touched_at', api_after(-2 * 86400)], ['daily_stats', 'stat_date', gmdate('Y-m-d', time() - 730 * 86400)]] as [$table, $column, $before]) {
        // Names come only from this constant allowlist; values always use bound parameters.
        $DB->prepare('DELETE FROM '.$table.' WHERE '.$column.'<?')->execute([$before]);
    }
    fwrite(STDOUT, "Cleanup complete. Risk/admin audit retention: {$days} days.\n");
} catch (Throwable $error) { fwrite(STDERR, 'Cleanup failed: '.get_class($error)."\n"); exit(1); }
