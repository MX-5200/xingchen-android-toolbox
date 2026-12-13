<?php
declare(strict_types=1);
/** Initial-only migration. Refuses a database containing any tables. Never web accessible. */
if (PHP_SAPI !== 'cli') { http_response_code(404); exit; }
if (($argv[1] ?? '') !== '--empty-database') {
    fwrite(STDERR, "Usage: php bin/migrate-initial.php --empty-database\nBack up the database first. This command refuses nonempty databases.\n"); exit(2);
}
try {
    $configFile = dirname(__DIR__).'/config.php';
    if (!is_file($configFile)) throw new RuntimeException('Missing private configuration');
    $config = require $configFile;
    $db = new PDO($config['db']['dsn'], $config['db']['user'], $config['db']['password'], [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_EMULATE_PREPARES => false]);
    if ($db->getAttribute(PDO::ATTR_DRIVER_NAME) !== 'mysql') throw new RuntimeException('MySQL required');
    $db->exec("SET time_zone = '+00:00'");
    $tables = $db->query('SHOW TABLES')->fetchAll(PDO::FETCH_COLUMN);
    if ($tables !== []) { fwrite(STDERR, "Refusing nonempty database. Inspect existing tables; do not repeat initial migration after partial failure.\n"); exit(3); }
    foreach (['001_initial.sql', '002_security_transactions.sql', '003_ai_credits.sql'] as $file) {
        $sql = preg_replace('/^\s*--[^\r\n]*$/m', '', (string)file_get_contents(dirname(__DIR__).'/migrations/'.$file));
        // These reviewed initial migrations contain simple statements and single-statement triggers.
        // Future migrations with stored programs must use a delimiter-aware migration runner.
        foreach (explode(';', $sql) as $statement) if (trim($statement) !== '') $db->exec($statement);
        fwrite(STDOUT, "Applied {$file}\n");
    }
    $triggers = (int)$db->query("SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND EVENT_OBJECT_TABLE='ai_credit_ledger'")->fetchColumn();
    if ($triggers !== 2) throw new RuntimeException('Ledger triggers missing');
    fwrite(STDOUT, "Initial migrations applied; ledger triggers verified.\n");
} catch (Throwable $error) {
    // DDL is not transactional on MySQL. Never retry automatically or expose DSN/SQL/password.
    fwrite(STDERR, 'Migration failed ('.get_class($error)."). Inspect schema before retry; no automatic rollback.\n"); exit(1);
}
