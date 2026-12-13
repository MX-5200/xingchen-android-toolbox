<?php
declare(strict_types=1);
require_once dirname(__DIR__).'/src/Core.php';
require_once dirname(__DIR__).'/src/Auth.php';
require_once dirname(__DIR__).'/src/Admin.php';
require_once dirname(__DIR__).'/src/Ai.php';

function ai_test_assert(bool $condition, string $message): void { if (!$condition) throw new RuntimeException($message); }
function ai_test_problem(string $code, callable $work): ApiProblem {
    try { $work(); } catch (ApiProblem $error) { ai_test_assert($error->error === $code, 'Expected '.$code.', got '.$error->error); return $error; }
    throw new RuntimeException('Expected error '.$code);
}
function ai_test_connect(): PDO {
    $dsn = getenv('XINGCHEN_AI_TEST_DSN') ?: getenv('XINGCHEN_TEST_DSN');
    if (!$dsn || !str_starts_with($dsn, 'mysql:')) throw new RuntimeException('Set XINGCHEN_AI_TEST_DSN to a dedicated MySQL test database');
    $db = new PDO($dsn, getenv('XINGCHEN_TEST_USER') ?: '', getenv('XINGCHEN_TEST_PASSWORD') ?: '', [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC, PDO::ATTR_EMULATE_PREPARES => false]);
    $name = (string)$db->query('SELECT DATABASE()')->fetchColumn();
    if (!preg_match('/^xingchen_(?:ai_test_|backend_test_ai)[a-z0-9_]+$/D', $name)) throw new RuntimeException('Refusing non-AI-test database: use xingchen_ai_test_<suffix>');
    $db->exec("SET time_zone='+00:00'");
    return $db;
}
function ai_test_initialize(PDO $db): void {
    $tables = $db->query('SHOW TABLES')->fetchAll(PDO::FETCH_COLUMN);
    if ($tables === []) {
        foreach (['001_initial.sql', '002_security_transactions.sql', '003_ai_credits.sql'] as $file) {
            $sql = preg_replace('/^\s*--[^\r\n]*$/m', '', (string)file_get_contents(dirname(__DIR__).'/migrations/'.$file)) ?? '';
            foreach (explode(';', $sql) as $statement) if (trim($statement) !== '') $db->exec($statement);
        }
        $db->exec('CREATE TABLE xingchen_ai_test_marker(id INT PRIMARY KEY,marker VARCHAR(80) NOT NULL) ENGINE=InnoDB');
        $db->exec("INSERT INTO xingchen_ai_test_marker VALUES(1,'xingchen-ai-tests-only')");
        return;
    }
    if (!in_array('xingchen_ai_test_marker', $tables, true) || $db->query('SELECT marker FROM xingchen_ai_test_marker WHERE id=1')->fetchColumn() !== 'xingchen-ai-tests-only') throw new RuntimeException('Refusing database without AI test marker');
}
function ai_test_context(): void {
    global $CONFIG;
    $CONFIG = ['privacy_version' => 'ai-tests-v1', 'ai_enabled' => true,
        'ai_allowed_upstream_hosts' => ['api.openai.com', 'api.anthropic.com', 'generativelanguage.googleapis.com', 'safe.example.invalid'],
        'ai_provider_keys' => ['test_provider' => 'env:XINGCHEN_AI_TEST_FAKE_KEY']];
    putenv('XINGCHEN_AI_TEST_FAKE_KEY=test-only-do-not-send');
    $_SERVER = ['REMOTE_ADDR' => '198.51.100.12', 'HTTP_X_XINGCHEN_DEVICE' => '01234567-89ab-4cde-8fab-0123456789ab', 'HTTP_USER_AGENT' => 'Xingchen AI tests'];
    $_GET = [];
}
function ai_test_user(string $role = 'user'): array {
    $id = api_uuid(); $email = $id.'@example.invalid';
    api_db()->prepare("INSERT INTO users(id,email,email_normalized,role,status,consent_version,consent_at,created_at) VALUES(?,?,?,?,'active',?,UTC_TIMESTAMP(),UTC_TIMESTAMP())")->execute([$id, $email, $email, $role, api_config()['privacy_version']]);
    $token = api_transaction(fn(): string => api_issue_session($id));
    return ['id' => $id, 'email' => $email, 'role' => $role, 'token' => $token];
}
function ai_test_login(array $user): void { $_SERVER['HTTP_AUTHORIZATION'] = 'Bearer '.$user['token']; }
function ai_test_model_body(int $price = 3): array {
    return ['name' => 'Test model '.api_uuid(), 'protocol' => 'openai_chat', 'base_url' => 'https://safe.example.invalid/v1', 'provider_model' => 'test-model', 'secret_alias' => 'test_provider', 'price_credits' => $price, 'max_output_tokens' => 64, 'enabled' => true];
}
function ai_test_model(array $developer, int $price = 3): string { ai_test_login($developer); return api_ai_model_create(ai_test_model_body($price))['id']; }
function ai_test_fund(array $developer, array $target, int $delta): array {
    ai_test_login($developer); return api_ai_adjust_credits($target['id'], ['request_id' => api_uuid(), 'delta' => $delta, 'reason' => 'AI integration test allocation']);
}
function ai_test_request(string $modelId, ?string $requestId = null): array {
    return ['request_id' => $requestId ?? api_uuid(), 'model_id' => $modelId, 'messages' => [['role' => 'system', 'content' => 'Test system'], ['role' => 'user', 'content' => 'Never contact an AI provider.']]];
}
function ai_test_wallet(string $userId): array {
    $q = api_db()->prepare('SELECT balance,reserved_credits FROM ai_credit_wallets WHERE user_id=?'); $q->execute([$userId]); $row = $q->fetch();
    return ['balance' => (int)($row['balance'] ?? 0), 'reserved_credits' => (int)($row['reserved_credits'] ?? 0)];
}
function ai_test_count(string $table, string $where = '1=1', array $params = []): int {
    if (!in_array($table, ['ai_requests', 'ai_credit_ledger', 'ai_daily_checkins', 'admin_audit_events', 'ai_models'], true)) throw new LogicException('Invalid AI test count table');
    $q = api_db()->prepare('SELECT COUNT(*) FROM '.$table.' WHERE '.$where); $q->execute($params); return (int)$q->fetchColumn();
}
function ai_test_invariant(string $userId): void {
    $wallet = ai_test_wallet($userId);
    $q = api_db()->prepare('SELECT COALESCE(SUM(delta),0) FROM ai_credit_ledger WHERE user_id=?'); $q->execute([$userId]);
    ai_test_assert($wallet['balance'] === (int)$q->fetchColumn(), 'Ledger sum must equal available balance');
    $q = api_db()->prepare("SELECT COALESCE(SUM(price_credits),0) FROM ai_requests WHERE user_id=? AND status IN ('reserved','running')"); $q->execute([$userId]);
    ai_test_assert($wallet['reserved_credits'] === (int)$q->fetchColumn(), 'Pending requests must equal reserved credits');
    ai_test_assert($wallet['balance'] >= 0 && $wallet['reserved_credits'] >= 0 && $wallet['balance'] + $wallet['reserved_credits'] <= AI_CREDIT_LIMIT, 'Wallet limits');
}
/** Separate PHP processes use separate PDO connections: this tests real InnoDB contention. */
function ai_test_spawn(array $payload): array {
    if (!function_exists('proc_open')) throw new RuntimeException('proc_open required for real concurrency tests');
    $process = proc_open([PHP_BINARY, __DIR__.'/ai_mysql.php', '--worker', base64_encode(json_encode($payload, JSON_THROW_ON_ERROR))], [0 => ['pipe','r'], 1 => ['pipe','w'], 2 => ['pipe','w']], $pipes);
    if (!is_resource($process)) throw new RuntimeException('Cannot start AI test process');
    fclose($pipes[0]); return [$process, $pipes[1], $pipes[2]];
}
function ai_test_collect(array $job): array {
    [$process, $output, $errors] = $job; $stdout = stream_get_contents($output); $stderr = stream_get_contents($errors); fclose($output); fclose($errors); $exit = proc_close($process);
    ai_test_assert($exit === 0, 'AI worker failed: '.$stderr.' '.$stdout);
    $result = json_decode($stdout, true, 32, JSON_THROW_ON_ERROR); ai_test_assert(is_array($result), 'AI worker JSON'); return $result;
}
function ai_test_until(int $milliseconds): void {
    $remaining = $milliseconds - (int)round(microtime(true) * 1000); if ($remaining > 0) usleep(min($remaining, 5000) * 1000);
}
