<?php
declare(strict_types=1);
if (PHP_SAPI !== 'cli') { http_response_code(404); exit; }
require_once __DIR__.'/TestSupport.php';
$DB = test_connect(); test_initialize($DB); $tests = [];
$tests['developer bootstrap, closed registration and OTP replay'] = function () {
    global $CONFIG;
    $CONFIG['registration_enabled'] = false; $email = $CONFIG['initial_developer_email'];
    test_problem('registration_closed', fn() => api_send_code(test_body('other@example.invalid'), 'register', fn() => true), 403);
    test_code($email, 'register'); $result = api_complete_auth(test_body($email), 'register');
    test_assert($result['user']['role'] === 'developer'); test_assert(test_count('users') === 1 && test_count('sessions') === 1 && test_count('email_codes') === 0);
    test_assert(test_count('admin_audit_events') === 1, 'Bootstrap must be audited');
    test_problem('account_exists', fn() => api_complete_auth(test_body($email), 'register'), 409);
    $CONFIG['initial_developer_email'] = 'changed-owner@example.invalid';
    test_code($CONFIG['initial_developer_email'], 'register');
    test_problem('registration_closed', fn() => api_complete_auth(test_body($CONFIG['initial_developer_email']), 'register'), 403);
    test_assert((int)api_db()->query("SELECT COUNT(*) FROM users WHERE role='developer'")->fetchColumn() === 1);
};
$tests['OTP, account and session roll back together on DB failure'] = function () {
    $email = 'rollback@example.invalid'; test_code($email, 'register'); test_failure_trigger('sessions');
    try {
        try { api_complete_auth(test_body($email), 'register'); throw new RuntimeException('Expected DB failure'); }
        catch (PDOException $error) { /* expected */ }
    } finally { test_drop_trigger(); }
    test_assert(test_count('users') === 0 && test_count('sessions') === 0 && test_count('email_codes') === 1, 'Code must survive failed account/session commit');
    $result = api_complete_auth(test_body($email), 'register'); test_assert($result['user']['role'] === 'user');
    test_assert(test_count('email_codes') === 0);
};
$tests['bad OTP attempts persist, saturate at five and are audited'] = function () {
    $user = test_user(); test_code($user['email']);
    for ($i = 0; $i < 5; ++$i) test_problem('invalid_code', fn() => api_complete_auth(test_body($user['email'], $i === 0 ? 'malformed' : '000000'), 'login'), 400);
    test_assert((int)api_db()->query('SELECT attempts FROM email_codes')->fetchColumn() === 5);
    test_problem('invalid_code', fn() => api_complete_auth(test_body($user['email']), 'login'));
    test_assert((int)api_db()->query('SELECT attempts FROM email_codes')->fetchColumn() === 5);
    test_assert(test_count('sessions') === 0 && test_count('auth_events') === 6);
    test_assert((int)api_db()->query("SELECT COUNT(*) FROM auth_events WHERE outcome='denied' AND action='login_verify'")->fetchColumn() === 6);
};
$tests['OTP installation binding, expiry and successful login replay'] = function () {
    $user = test_user(); test_code($user['email']); $device = $_SERVER['HTTP_X_XINGCHEN_DEVICE']; $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = api_uuid();
    test_problem('invalid_code', fn() => api_complete_auth(test_body($user['email']), 'login')); $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = $device;
    api_db()->prepare('UPDATE email_codes SET expires_at=?')->execute([api_now()]);
    test_problem('invalid_code', fn() => api_complete_auth(test_body($user['email']), 'login'));
    test_code($user['email']); $result = api_complete_auth(test_body($user['email']), 'login');
    test_assert(strlen($result['token']) === 43); test_assert(api_db()->query('SELECT token_hash FROM sessions')->fetchColumn() === hash('sha256', $result['token']));
    test_problem('invalid_code', fn() => api_complete_auth(test_body($user['email']), 'login')); test_assert(test_count('sessions') === 1);
};
$tests['send cooldown applies across register/login and after delivery failure'] = function () {
    $user = test_user();
    api_send_code(test_body($user['email']), 'login', fn() => true);
    test_problem('rate_limited', fn() => api_send_code(test_body($user['email']), 'register', fn() => true), 429);
    api_db()->prepare('UPDATE rate_limit_events SET created_at=?')->execute([api_after(-61)]);
    test_problem('mail_unavailable', fn() => api_send_code(test_body($user['email']), 'login', fn() => false), 503);
    test_assert(test_count('email_codes') === 0); test_problem('rate_limited', fn() => api_send_code(test_body($user['email']), 'login', fn() => true));
};
$tests['late failed mail delivery never deletes a newer OTP'] = function () {
    $user = test_user(); $newDelivery = api_uuid();
    test_problem('mail_unavailable', fn() => api_send_code(test_body($user['email']), 'login', function () use ($newDelivery) {
        api_db()->prepare('UPDATE email_codes SET delivery_id=?')->execute([$newDelivery]); return false;
    }));
    test_assert(api_db()->query('SELECT delivery_id FROM email_codes')->fetchColumn() === $newDelivery);
};
$tests['rolling email send quota survives new codes and purpose switches'] = function () {
    $user = test_user();
    for ($i = 0; $i < 5; ++$i) {
        if ($i > 0) api_db()->prepare('UPDATE rate_limit_events SET created_at=?')->execute([api_after(-61)]);
        api_send_code(test_body($user['email']), 'login', fn() => true);
    }
    api_db()->prepare('UPDATE rate_limit_events SET created_at=?')->execute([api_after(-61)]);
    test_problem('rate_limited', fn() => api_send_code(test_body($user['email']), 'login', fn() => true), 429);
    test_assert((int)api_db()->query("SELECT COUNT(*) FROM auth_events WHERE outcome='accepted'")->fetchColumn() === 5);
};
$tests['IP send quota cannot be bypassed by rotating emails and devices'] = function () {
    for ($i = 0; $i < 12; ++$i) { $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = api_uuid(); api_send_code(test_body('quota'.$i.'@example.invalid'), 'register', fn() => true); }
    $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = api_uuid(); test_problem('rate_limited', fn() => api_send_code(test_body('quota13@example.invalid'), 'register', fn() => true), 429);
};
$tests['verification email quota persists across devices and code replacement'] = function () {
    $user = test_user();
    for ($i = 0; $i < 15; ++$i) {
        $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = api_uuid(); test_code($user['email']);
        test_problem('invalid_code', fn() => api_complete_auth(test_body($user['email'], '000000'), 'login'));
    }
    test_code($user['email']); test_problem('rate_limited', fn() => api_complete_auth(test_body($user['email']), 'login'), 429);
    test_assert(test_count('sessions') === 0);
};
$tests['invalid sessions are 401; blocked accounts are 403 and recover after expiry'] = function () {
    $owner = test_user('developer'); $user = test_user(); $token = test_token($user);
    test_assert(api_auth()['id'] === $user['id']); $ban = test_raw_ban($owner, 'account', $user['id']);
    test_problem('network_access_blocked', fn() => api_auth(), 403); test_assert(test_count('sessions') === 1);
    api_db()->prepare('UPDATE bans SET expires_at=? WHERE id=?')->execute([api_after(-1), $ban]); test_assert(api_auth()['id'] === $user['id']);
    api_db()->prepare("UPDATE users SET status='disabled' WHERE id=?")->execute([$user['id']]); test_problem('network_access_blocked', fn() => api_auth(), 403);
    test_assert(api_auth(true, false)['id'] === $user['id'], 'Blocked user must be able to logout');
    api_db()->prepare('UPDATE sessions SET expires_at=?')->execute([api_now()]); test_problem('session_invalid', fn() => api_auth(), 401);
    $_SERVER['HTTP_AUTHORIZATION'] = 'Bearer '.str_repeat('A', 43); test_problem('session_invalid', fn() => api_auth(), 401);
};
$tests['session installation mismatch does not masquerade as a ban'] = function () {
    $user = test_user(); test_token($user); $_SERVER['HTTP_X_XINGCHEN_DEVICE'] = api_uuid();
    test_problem('session_device_mismatch', fn() => api_auth(), 401);
};
$tests['admin can manage ordinary account bans only'] = function () {
    $admin = test_user('admin'); $otherAdmin = test_user('admin'); $owner = test_user('developer'); $ordinary = test_user(); test_token($admin);
    test_problem('forbidden', fn() => api_create_ban($otherAdmin['id'], ['reason' => 'test']));
    test_problem('protected_account', fn() => api_create_ban($owner['id'], ['reason' => 'test']));
    test_problem('forbidden', fn() => api_create_ban($ordinary['id'], ['type' => 'ip', 'value' => '203.0.113.9', 'reason' => 'test']));
    test_problem('forbidden', fn() => api_create_ban($ordinary['id'], ['type' => 'device', 'value' => api_uuid(), 'reason' => 'test']));
    test_assert(test_count('bans') === 0); $result = api_create_ban($ordinary['id'], ['reason' => 'test']);
    test_assert((int)$result['ban_id'] > 0); api_revoke_ban((string)$result['ban_id']);
    test_assert(api_db()->query('SELECT revoked_at FROM bans')->fetchColumn() !== null);
    test_assert((int)api_db()->query("SELECT COUNT(*) FROM admin_audit_events WHERE outcome='denied'")->fetchColumn() === 4);
};
$tests['admin cannot revoke IP/device/developer-created or privileged-target bans'] = function () {
    $owner = test_user('developer'); $admin = test_user('admin'); $ordinary = test_user(); $otherAdmin = test_user('admin'); test_token($admin);
    $bans = [test_raw_ban($owner, 'ip', '203.0.113.9'), test_raw_ban($owner, 'device', api_uuid()), test_raw_ban($owner, 'account', $ordinary['id']), test_raw_ban($admin, 'account', $owner['id']), test_raw_ban($admin, 'account', $otherAdmin['id'])];
    foreach ($bans as $id) test_problem('forbidden', fn() => api_revoke_ban($id));
    test_assert((int)api_db()->query('SELECT COUNT(*) FROM bans WHERE revoked_at IS NOT NULL')->fetchColumn() === 0);
    // The fixture deliberately includes a legacy ban on owner; use an unblocked developer to repair it.
    test_token(test_user('developer')); foreach ($bans as $id) api_revoke_ban($id);
    test_assert((int)api_db()->query('SELECT COUNT(*) FROM bans WHERE revoked_at IS NOT NULL')->fetchColumn() === count($bans));
};
$tests['developer role change revokes sessions; developer role stays protected'] = function () {
    $owner = test_user('developer'); $admin = test_user('admin'); $ordinary = test_user(); $oldToken = test_token($admin);
    test_problem('forbidden', fn() => api_change_role($ordinary['id'], ['role' => 'admin'])); test_problem('forbidden', fn() => api_settings_update(['registration_enabled' => false]));
    test_token($owner); test_problem('protected_account', fn() => api_change_role($owner['id'], ['role' => 'user']));
    api_change_role($admin['id'], ['role' => 'user']); $_SERVER['HTTP_AUTHORIZATION'] = 'Bearer '.$oldToken;
    test_problem('session_invalid', fn() => api_auth(), 401);
    test_token($admin); test_problem('forbidden', fn() => api_notice_create(['title' => 'test', 'body' => 'test']));
};
$tests['privileged writes re-read current role and ban state'] = function () {
    $owner = test_user('developer'); $admin = test_user('admin'); $ordinary = test_user(); test_token($admin);
    api_db()->prepare("UPDATE users SET role='user' WHERE id=?")->execute([$admin['id']]);
    test_problem('forbidden', fn() => api_create_ban($ordinary['id'], ['reason' => 'test']));
    api_db()->prepare("UPDATE users SET role='admin' WHERE id=?")->execute([$admin['id']]); test_raw_ban($owner, 'account', $admin['id']);
    test_problem('network_access_blocked', fn() => api_create_ban($ordinary['id'], ['reason' => 'test']), 403); test_assert(test_count('bans') === 1);
};
$tests['developer cannot self-block the active network or installation'] = function () {
    $owner = test_user('developer'); $ordinary = test_user(); test_token($owner);
    test_problem('self_block_forbidden', fn() => api_create_ban($ordinary['id'], ['type' => 'ip', 'value' => api_ip(), 'reason' => 'test']), 403);
    test_problem('self_block_forbidden', fn() => api_create_ban($ordinary['id'], ['type' => 'device', 'value' => api_device_id(), 'reason' => 'test']), 403);
    test_assert(test_count('bans') === 0);
};
$tests['response IDs and audit targets remain the actual business IDs'] = function () {
    $owner = test_user('developer'); $ordinary = test_user(); test_token($owner);
    for ($i = 0; $i < 7; ++$i) api_audit_admin($owner, 'test', 'user', $ordinary['id']);
    $notice = api_notice_create(['title' => '<script>test</script>', 'body' => '<img onerror=test>', 'status' => 'published', 'pinned' => true]);
    $q = api_db()->prepare('SELECT title FROM announcements WHERE id=?'); $q->execute([$notice['id']]); test_assert($q->fetchColumn() === '<script>test</script>');
    $audit = api_db()->query("SELECT target_id FROM admin_audit_events WHERE action='notice_create' ORDER BY id DESC LIMIT 1")->fetchColumn(); test_assert($audit === (string)$notice['id']);
    $ban = api_create_ban($ordinary['id'], ['reason' => 'Private reason']); $q = api_db()->prepare('SELECT id FROM bans WHERE id=?'); $q->execute([$ban['ban_id']]); test_assert((int)$q->fetchColumn() === $ban['ban_id']);
    $entry = api_db()->query("SELECT target_id,details FROM admin_audit_events WHERE action='ban_create' ORDER BY id DESC LIMIT 1")->fetch(PDO::FETCH_ASSOC);
    test_assert($entry['target_id'] === $ordinary['id']); test_assert(!str_contains($entry['details'], 'Private reason'));
};
$tests['privileged mutation rolls back if durable audit write fails'] = function () {
    $owner = test_user('developer'); test_token($owner); test_failure_trigger('admin_audit_events');
    try { try { api_notice_create(['title' => 'test', 'body' => 'test']); throw new RuntimeException('Expected audit DB failure'); } catch (PDOException $error) { /* expected */ } }
    finally { test_drop_trigger(); }
    test_assert(test_count('announcements') === 0, 'Unaudited privileged write must not commit');
};
$tests['date validation, canonical IPs and trusted proxy chain'] = function () {
    global $CONFIG;
    test_problem('invalid_date', fn() => api_datetime('2026-02-30 12:00:00')); test_problem('invalid_date', fn() => api_datetime(api_after(-1), true));
    test_assert(api_canonical_ip('2001:0db8:0:0:0:0:0:1') === '2001:db8::1');
    $CONFIG['trusted_proxies'] = ['192.0.2.1']; $_SERVER['REMOTE_ADDR'] = '192.0.2.1'; $_SERVER['HTTP_X_FORWARDED_FOR'] = '203.0.113.99, 198.51.100.10';
    test_assert(api_ip() === '198.51.100.10', 'Do not trust spoofed leftmost XFF');
    $_SERVER['REMOTE_ADDR'] = '192.0.2.2'; test_assert(api_ip() === '192.0.2.2');
    test_assert(api_android_api() === 35); $_SERVER['HTTP_X_XINGCHEN_ANDROID_API'] = '0'; test_assert(api_android_api() === null);
};
$tests['risk retention and unconfigured mail fail closed'] = function () {
    global $CONFIG;
    test_assert(api_retention_days() === 180); $CONFIG['risk_log_retention_days'] = 999; test_assert(api_retention_days() === 365);
    $CONFIG['risk_log_retention_days'] = 1; test_assert(api_retention_days() === 30);
    test_assert(api_send_email_code('someone@example.invalid', '123456') === false);
    $CONFIG['mail']['transport'] = 'mail'; $CONFIG['mail']['from_name'] = "Name\r\nBcc: attacker@example.invalid";
    test_assert(api_send_email_code('someone@example.invalid', '123456') === false);
};
$failures = 0;
foreach ($tests as $name => $work) {
    try { test_reset(); $work(); fwrite(STDOUT, 'PASS '.$name."\n"); }
    catch (Throwable $error) { ++$failures; $detail = $error instanceof PDOException ? get_class($error) : $error->getMessage(); fwrite(STDERR, 'FAIL '.$name.': '.$detail."\n"); }
}
fwrite(STDOUT, count($tests).' tests; '.$failures.' failures; driver='.$DB->getAttribute(PDO::ATTR_DRIVER_NAME)."\n");
exit($failures === 0 ? 0 : 1);
