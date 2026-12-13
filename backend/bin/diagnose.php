<?php
declare(strict_types=1);
/** Private read-only CLI diagnosis. Never print exception messages, DSNs or secrets. */
if (PHP_SAPI !== 'cli') { http_response_code(404); exit; }
ini_set('display_errors', '0');
$stage = 'configuration';
try {
    $configFile = dirname(__DIR__).'/config.php';
    if (!is_file($configFile)) throw new RuntimeException('Configuration missing');
    $config = require $configFile;
    if (!is_array($config) || !isset($config['db']['dsn'], $config['db']['user'], $config['db']['password'])) throw new RuntimeException('Configuration invalid');
    $stage = 'database_connect';
    $db = new PDO($config['db']['dsn'], $config['db']['user'], $config['db']['password'], [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_EMULATE_PREPARES => false]);
    $stage = 'database_timezone';
    $db->exec("SET time_zone = '+00:00'");
    $stage = 'schema_read';
    $tables = $db->query('SHOW TABLES')->fetchAll(PDO::FETCH_COLUMN);
    $q = $db->query("SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND EVENT_OBJECT_TABLE='ai_credit_ledger'");
    echo json_encode(['ok' => true, 'table_count' => count($tables), 'tables' => $tables, 'ledger_triggers' => (int)$q->fetchColumn()], JSON_UNESCAPED_SLASHES).PHP_EOL;
} catch (Throwable $error) {
    $code = (string)$error->getCode();
    echo json_encode(['ok' => false, 'stage' => $stage, 'class' => get_class($error), 'code' => preg_match('/^[A-Za-z0-9]{1,10}$/D', $code) ? $code : 'unknown'], JSON_UNESCAPED_SLASHES).PHP_EOL;
    exit(1);
}
