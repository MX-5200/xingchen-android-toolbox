<?php
declare(strict_types=1);

function api_bootstrap_email(): ?string {
    $email = strtolower(trim((string)(api_config()['initial_developer_email'] ?? '')));
    return strlen($email) <= 254 && filter_var($email, FILTER_VALIDATE_EMAIL) ? $email : null;
}
function api_registration_allowed(string $email): void {
    if (api_dynamic_setting('registration_enabled', (bool)(api_config()['registration_enabled'] ?? false)) === true) return;
    // A disabled public registration switch must not strand an uninitialized owner.
    if (api_bootstrap_email() === $email && !(int)api_db()->query("SELECT COUNT(*) FROM users WHERE role='developer'")->fetchColumn()) return;
    api_fail(403, 'registration_closed', '当前暂不开放注册');
}
/** The caller holds privileged-state until the user INSERT and session commit finish. */
function api_registration_role(string $email): string {
    if (!api_db()->inTransaction()) throw new LogicException('Bootstrap requires a transaction');
    if (api_bootstrap_email() !== $email) return 'user';
    if ((int)api_db()->query("SELECT COUNT(*) FROM users WHERE role='developer'")->fetchColumn() !== 0) api_fail(409, 'developer_bootstrap_complete', '开发者账号已初始化，请使用登录');
    return 'developer';
}
/** Commit quotas/failure counters on expected authentication errors; roll back database failures. */
function api_auth_attempt(string $email, string $action, callable $work, bool $privilegedState = false): mixed {
    $result = api_transaction(function () use ($email, $action, $work, $privilegedState) {
        if ($privilegedState) api_lock('privileged-state');
        try { return $work(); }
        catch (ApiProblem $error) {
            // Accepted attempts are audited, including invalid codes. Repeated 429s do not grow the audit table.
            if ($error->status !== 429) api_log_auth(null, $email, $action, 'denied');
            return $error;
        }
    });
    if ($result instanceof ApiProblem) throw $result;
    return $result;
}
function api_send_code(array $body, string $purpose, ?callable $sender = null): array {
    api_enum($purpose, ['register', 'login'], 'invalid_purpose'); api_privacy_ack($body);
    $email = api_email($body['email'] ?? null); $device = api_device_id();
    $delivery = api_auth_attempt($email, 'code_'.$purpose, function () use ($email, $device, $purpose) {
        api_rate_consume([
            ['otp-send:ip:'.api_ip(), 12, 3600], ['otp-send:device:'.$device, 12, 3600],
            ['otp-send:email:'.$email, 5, 3600], ['otp-send:email:'.$email, 1, 60],
        ]);
        api_lock('auth-email:'.$email);
        $db = api_db(); $q = $db->prepare('SELECT id,status FROM users WHERE email_normalized=?'); $q->execute([$email]); $user = $q->fetch(PDO::FETCH_ASSOC);
        api_require_not_banned($user ? (string)$user['id'] : null, $user ? (string)$user['status'] : 'active');
        if ($purpose === 'register') { if ($user) api_fail(409, 'account_exists', '此邮箱已注册，请使用登录'); api_registration_allowed($email); }
        elseif (!$user) api_fail(404, 'account_not_found', '邮箱尚未注册或不可用');
        $code = (string)random_int(100000, 999999); $id = api_uuid(); $now = api_now();
        $sql = 'INSERT INTO email_codes(email_normalized,purpose,code_hash,attempts,expires_at,created_at,request_ip,device_id,delivery_id) VALUES(?,?,?,0,?,?,?,?,?)';
        $sql .= api_mysql()
            ? ' ON DUPLICATE KEY UPDATE code_hash=VALUES(code_hash),attempts=0,expires_at=VALUES(expires_at),created_at=VALUES(created_at),request_ip=VALUES(request_ip),device_id=VALUES(device_id),delivery_id=VALUES(delivery_id)'
            : ' ON CONFLICT(email_normalized,purpose) DO UPDATE SET code_hash=excluded.code_hash,attempts=0,expires_at=excluded.expires_at,created_at=excluded.created_at,request_ip=excluded.request_ip,device_id=excluded.device_id,delivery_id=excluded.delivery_id';
        $db->prepare($sql)->execute([$email, $purpose, password_hash($code, PASSWORD_DEFAULT), api_after(600), $now, api_ip(), $device, $id]);
        api_log_auth($user['id'] ?? null, $email, 'code_'.$purpose, 'accepted');
        return ['code' => $code, 'id' => $id, 'user_id' => $user['id'] ?? null];
    });
    // Mail can block or time out. Never hold DB locks while waiting for a remote SMTP server.
    $sent = false;
    try { $sent = ($sender ?? 'api_send_email_code')($email, $delivery['code']) === true; }
    catch (Throwable $error) { error_log('xingchen-mail: transport failure'); }
    if (!$sent) {
        api_transaction(function () use ($email, $purpose, $delivery) {
            api_lock('auth-email:'.$email);
            // A late failed send must not remove a newer code requested by the user.
            api_db()->prepare('DELETE FROM email_codes WHERE email_normalized=? AND purpose=? AND delivery_id=?')->execute([$email, $purpose, $delivery['id']]);
            api_log_auth($delivery['user_id'], $email, 'mail_'.$purpose, 'failed');
        });
        api_fail(503, 'mail_unavailable', '邮件发送暂不可用，请稍后再试');
    }
    return ['message' => '验证码已发送，10 分钟内有效'];
}
/** Used only in the account/session transaction; verification never commits independently. */
function api_consume_code(string $email, string $purpose, mixed $input): void {
    if (!api_db()->inTransaction()) throw new LogicException('OTP consumption requires a transaction');
    $q = api_db()->prepare('SELECT code_hash,attempts,expires_at,device_id FROM email_codes WHERE email_normalized=? AND purpose=?'.api_for_update());
    $q->execute([$email, $purpose]); $row = $q->fetch(PDO::FETCH_ASSOC);
    $valid = is_string($input) && preg_match('/^\d{6}$/D', $input) === 1 && $row
        && (string)$row['expires_at'] > api_now() && (int)$row['attempts'] < 5
        && hash_equals((string)$row['device_id'], api_device_id()) && password_verify($input, (string)$row['code_hash']);
    if (!$valid) {
        if ($row) api_db()->prepare('UPDATE email_codes SET attempts=CASE WHEN attempts<5 THEN attempts+1 ELSE 5 END WHERE email_normalized=? AND purpose=?')->execute([$email, $purpose]);
        api_fail(400, 'invalid_code', '验证码无效或已过期，请在请求验证码的安装实例内使用');
    }
    api_db()->prepare('DELETE FROM email_codes WHERE email_normalized=? AND purpose=?')->execute([$email, $purpose]);
}
function api_issue_session(string $userId): string {
    if (!api_db()->inTransaction()) throw new LogicException('Session creation requires a transaction');
    $token = rtrim(strtr(base64_encode(random_bytes(32)), '+/', '-_'), '=');
    $q = api_db()->prepare('INSERT INTO sessions(token_hash,user_id,device_id,request_ip,user_agent,created_at,expires_at) VALUES(?,?,?,?,?,?,?)');
    $q->execute([hash('sha256', $token), $userId, api_device_id(), api_ip(), api_user_agent(), api_now(), api_after(30 * 86400)]);
    return $token;
}
function api_complete_auth(array $body, string $mode): array {
    api_enum($mode, ['register', 'login'], 'invalid_purpose'); api_privacy_ack($body);
    $email = api_email($body['email'] ?? null); $device = api_device_id();
    return api_auth_attempt($email, $mode.'_verify', function () use ($email, $device, $body, $mode) {
        api_rate_consume([
            ['otp-verify:ip:'.api_ip(), 60, 3600], ['otp-verify:device:'.$device, 30, 3600], ['otp-verify:email:'.$email, 15, 3600],
        ]);
        api_lock('auth-email:'.$email);
        $db = api_db(); $q = $db->prepare('SELECT id,email,role,status,created_at FROM users WHERE email_normalized=?'.api_for_update()); $q->execute([$email]); $user = $q->fetch(PDO::FETCH_ASSOC);
        api_require_not_banned($user ? (string)$user['id'] : null, $user ? (string)$user['status'] : 'active');
        if ($mode === 'register') {
            if ($user) api_fail(409, 'account_exists', '此邮箱已注册，请使用登录');
            api_registration_allowed($email);
            $role = api_registration_role($email);
        } elseif (!$user) api_fail(401, 'account_unavailable', '账号当前不可用');
        // All preconditions that may reject an otherwise valid code have now been checked.
        api_consume_code($email, $mode, $body['code'] ?? null);
        $now = api_now();
        if ($mode === 'register') {
            $id = api_uuid();
            $db->prepare("INSERT INTO users(id,email,email_normalized,role,status,consent_version,consent_at,created_at,last_login_at) VALUES(?,?,?,?,'active',?,?,?,?)")
                ->execute([$id, $email, $email, $role, api_config()['privacy_version'], $now, $now, $now]);
            $user = ['id' => $id, 'email' => $email, 'role' => $role, 'created_at' => $now];
            if ($role === 'developer') api_audit_admin($user, 'developer_bootstrap', 'user', $id, 'allowed', ['role' => $role]);
        } else {
            $db->prepare('UPDATE users SET consent_version=?,consent_at=?,last_login_at=? WHERE id=?')->execute([api_config()['privacy_version'], $now, $now, $user['id']]);
        }
        $token = api_issue_session((string)$user['id']);
        api_log_auth((string)$user['id'], $email, $mode, 'success');
        return ['token' => $token, 'expires_in' => 2592000, 'user' => api_public_user($user)];
    }, true);
}
