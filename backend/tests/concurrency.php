<?php
declare(strict_types=1);
if (PHP_SAPI !== 'cli') { http_response_code(404); exit; }
require_once __DIR__.'/TestSupport.php';
if (!getenv('XINGCHEN_TEST_DSN')) { fwrite(STDERR, "A guarded isolated MySQL test DSN is required; see tests/README.md.\n"); exit(2); }
if (($argv[1] ?? '') === 'worker') {
    try {
        $payload = json_decode((string)base64_decode($argv[2] ?? '', true), true, 16, JSON_THROW_ON_ERROR);
        $DB = test_connect(); test_context(); $DB->exec('SET SESSION innodb_lock_wait_timeout=10');
        if (isset($payload['device'])) $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = $payload['device'];
        if (isset($payload['token'])) $_SERVER['HTTP_AUTHORIZATION'] = 'Bearer '.$payload['token'];
        fwrite(STDOUT, "READY\n"); fflush(STDOUT); if (trim((string)fgets(STDIN)) !== 'GO') exit(2);
        try {
            $data = match ($payload['operation']) {
                'send' => api_send_code(test_body($payload['email']), $payload['purpose'] ?? 'register', fn() => true),
                'verify' => api_complete_auth(test_body($payload['email'], $payload['code'] ?? '123456'), $payload['purpose'] ?? 'register'),
                'notice' => api_notice_create(['title' => 'Race test', 'body' => 'Race test']),
                'role' => api_change_role($payload['target'], ['role' => $payload['role']]),
                'revoke' => api_revoke_ban($payload['ban_id']),
                default => throw new RuntimeException('Unknown worker operation'),
            };
            unset($data['token']); $result = ['status' => 'ok'];
        } catch (ApiProblem $error) { $result = ['status' => 'denied', 'error' => $error->error]; }
        catch (Throwable $error) { $result = ['status' => 'failure', 'error' => get_class($error)]; }
        fwrite(STDOUT, json_encode($result, JSON_THROW_ON_ERROR)."\n"); exit($result['status'] === 'failure' ? 1 : 0);
    } catch (Throwable $error) { fwrite(STDERR, 'Worker failure: '.get_class($error)."\n"); exit(1); }
}
function race(array $payloads): array {
    $workers = [];
    try {
        foreach ($payloads as $payload) {
            $pipes = []; $encoded = base64_encode(json_encode($payload, JSON_THROW_ON_ERROR));
            $process = proc_open([PHP_BINARY, __FILE__, 'worker', $encoded], [0 => ['pipe', 'r'], 1 => ['pipe', 'w'], 2 => ['pipe', 'w']], $pipes, dirname(__DIR__));
            if (!is_resource($process)) throw new RuntimeException('Cannot start PHP worker');
            foreach ($pipes as $pipe) stream_set_timeout($pipe, 30);
            $workers[] = ['process' => $process, 'pipes' => $pipes];
        }
        foreach ($workers as $worker) test_assert(trim((string)fgets($worker['pipes'][1])) === 'READY', 'Worker not ready');
        foreach ($workers as $worker) { fwrite($worker['pipes'][0], "GO\n"); fclose($worker['pipes'][0]); }
        $results = [];
        foreach ($workers as &$worker) {
            $output = trim((string)stream_get_contents($worker['pipes'][1])); $errors = stream_get_contents($worker['pipes'][2]);
            fclose($worker['pipes'][1]); fclose($worker['pipes'][2]); $exit = proc_close($worker['process']); $worker['process'] = null;
            test_assert($exit === 0 && $errors === '', 'Concurrent worker failed');
            $result = json_decode($output, true, 8, JSON_THROW_ON_ERROR); test_assert($result['status'] !== 'failure', 'Unexpected concurrent error'); $results[] = $result;
        } unset($worker);
        return $results;
    } finally {
        foreach ($workers as $worker) if (is_resource($worker['process'])) { proc_terminate($worker['process']); foreach ($worker['pipes'] as $pipe) if (is_resource($pipe)) fclose($pipe); proc_close($worker['process']); }
    }
}
function race_ok(array $results): int { return count(array_filter($results, fn($r) => $r['status'] === 'ok')); }
$DB = test_connect(); test_initialize($DB); $tests = [];
$tests['concurrent first-developer bootstrap creates exactly one owner'] = function () {
    $email = api_config()['initial_developer_email']; test_code($email, 'register');
    $results = race(array_fill(0, 8, ['operation' => 'verify', 'purpose' => 'register', 'email' => $email]));
    test_assert(race_ok($results) === 1, 'Bootstrap was not single-use');
    test_assert(test_count('users') === 1 && (int)api_db()->query("SELECT COUNT(*) FROM users WHERE role='developer'")->fetchColumn() === 1);
    test_assert(test_count('sessions') === 1 && test_count('email_codes') === 0);
};
$tests['concurrent send requests cannot bypass the email cooldown'] = function () {
    $email = 'send-race@example.invalid'; $results = race(array_fill(0, 8, ['operation' => 'send', 'email' => $email]));
    test_assert(race_ok($results) === 1, 'Email cooldown bypassed'); test_assert(test_count('email_codes') === 1);
};
$tests['concurrent rotating identities cannot bypass the IP hourly limit'] = function () {
    for ($i = 0; $i < 8; ++$i) api_transaction(fn() => api_rate_consume([['otp-send:ip:'.api_ip(), 12, 3600]]));
    $payloads = [];
    for ($i = 0; $i < 8; ++$i) $payloads[] = ['operation' => 'send', 'email' => 'ip-race'.$i.'@example.invalid', 'device' => api_uuid()];
    $results = race($payloads); test_assert(race_ok($results) === 4, 'IP hourly quota bypassed'); test_assert(test_count('email_codes') === 4);
};
$tests['concurrent OTP verification yields one session'] = function () {
    $user = test_user(); test_code($user['email']); $results = race(array_fill(0, 8, ['operation' => 'verify', 'purpose' => 'login', 'email' => $user['email']]));
    test_assert(race_ok($results) === 1 && test_count('sessions') === 1 && test_count('email_codes') === 0, 'OTP replay under concurrency');
};
$tests['concurrent invalid codes cannot lose the attempt counter'] = function () {
    $user = test_user(); test_code($user['email']); $results = race(array_fill(0, 8, ['operation' => 'verify', 'purpose' => 'login', 'email' => $user['email'], 'code' => '000000']));
    test_assert(race_ok($results) === 0 && (int)api_db()->query('SELECT attempts FROM email_codes')->fetchColumn() === 5);
    test_assert(test_count('auth_events') === 8 && test_count('sessions') === 0);
};
$tests['admin action and demotion obey one committed authorization order'] = function () {
    $owner = test_user('developer'); $admin = test_user('admin'); $adminToken = test_token($admin); $ownerToken = test_token($owner);
    $results = race([['operation' => 'notice', 'token' => $adminToken], ['operation' => 'role', 'token' => $ownerToken, 'target' => $admin['id'], 'role' => 'user']]);
    test_assert($results[1]['status'] === 'ok');
    $roleAudit = (int)api_db()->query("SELECT id FROM admin_audit_events WHERE action='role_update' AND outcome='allowed'")->fetchColumn();
    $noticeAudit = api_db()->query("SELECT id FROM admin_audit_events WHERE action='notice_create' AND outcome='allowed'")->fetchColumn();
    test_assert($noticeAudit === false || (int)$noticeAudit < $roleAudit, 'Stale administrator privilege committed after demotion');
    test_assert(test_count('announcements') === ($noticeAudit === false ? 0 : 1));
};
$tests['ban revoke and target promotion obey the same authorization order'] = function () {
    $owner = test_user('developer'); $admin = test_user('admin'); $ordinary = test_user(); $banId = test_raw_ban($admin, 'account', $ordinary['id']);
    $adminToken = test_token($admin); $ownerToken = test_token($owner);
    $results = race([['operation' => 'revoke', 'token' => $adminToken, 'ban_id' => $banId], ['operation' => 'role', 'token' => $ownerToken, 'target' => $ordinary['id'], 'role' => 'admin']]);
    test_assert($results[1]['status'] === 'ok'); $roleAudit = (int)api_db()->query("SELECT id FROM admin_audit_events WHERE action='role_update' AND outcome='allowed'")->fetchColumn();
    $revokeAudit = api_db()->query("SELECT id FROM admin_audit_events WHERE action='ban_revoke' AND outcome='allowed'")->fetchColumn();
    test_assert($revokeAudit === false || (int)$revokeAudit < $roleAudit, 'Administrator changed a privileged target ban after promotion');
};
$failed = 0;
foreach ($tests as $name => $work) {
    try { test_reset(); $work(); fwrite(STDOUT, 'PASS '.$name."\n"); }
    catch (Throwable $error) { ++$failed; fwrite(STDERR, 'FAIL '.$name.': '.($error instanceof PDOException ? get_class($error) : $error->getMessage())."\n"); }
}
fwrite(STDOUT, count($tests).' concurrent tests; '.$failed." failures; driver=mysql\n"); exit($failed === 0 ? 0 : 1);
