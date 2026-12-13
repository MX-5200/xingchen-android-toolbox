<?php
declare(strict_types=1);

/** Expected client error; the HTTP boundary renders this without exposing internals. */
final class ApiProblem extends RuntimeException {
    public function __construct(public readonly int $status, public readonly string $error, string $message) { parent::__construct($message); }
}
function api_now(): string { return gmdate('Y-m-d H:i:s'); }
function api_after(int $seconds): string { return gmdate('Y-m-d H:i:s', time() + $seconds); }
function api_config(): array { global $CONFIG; return $CONFIG; }
function api_db(): PDO { global $DB; return $DB; }
function api_mysql(): bool { return api_db()->getAttribute(PDO::ATTR_DRIVER_NAME) === 'mysql'; }
function api_for_update(): string { return api_mysql() ? ' FOR UPDATE' : ''; }
function api_fail(int $status, string $code, string $message): never { throw new ApiProblem($status, $code, $message); }
function api_json(int $status, array $data): never {
    http_response_code($status);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store');
    echo json_encode($data, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_INVALID_UTF8_SUBSTITUTE);
    exit;
}
function api_ok(array $data = []): never { api_json(200, ['ok' => true] + $data); }
function api_body(): array {
    if ((int)($_SERVER['CONTENT_LENGTH'] ?? 0) > 16384) api_fail(413, 'body_too_large', '请求内容过大');
    $raw = file_get_contents('php://input', false, null, 0, 16385);
    if ($raw === false || strlen($raw) > 16384) api_fail(413, 'body_too_large', '请求内容过大');
    if ($raw === '') return [];
    $value = json_decode($raw, false, 32, JSON_THROW_ON_ERROR);
    if (!$value instanceof stdClass) api_fail(400, 'invalid_json', '请求必须是 JSON 对象');
    return (array)$value;
}
function api_text(mixed $value, int $max, string $code = 'invalid_value', bool $empty = false): string {
    if (!is_string($value) || !mb_check_encoding($value, 'UTF-8')) api_fail(400, $code, '文字格式无效');
    $value = trim($value);
    if ((!$empty && $value === '') || mb_strlen($value, 'UTF-8') > $max) api_fail(400, $code, '文字长度无效');
    return $value;
}
function api_enum(mixed $value, array $allowed, string $code): string {
    if (!is_string($value) || !in_array($value, $allowed, true)) api_fail(400, $code, '参数选项无效');
    return $value;
}
function api_datetime(mixed $value, bool $future = false): ?string {
    if ($value === null || $value === '') return null;
    if (!is_string($value)) api_fail(400, 'invalid_date', '时间必须为 UTC YYYY-MM-DD HH:MM:SS');
    $date = DateTimeImmutable::createFromFormat('!Y-m-d H:i:s', $value, new DateTimeZone('UTC'));
    if ($date === false || $date->format('Y-m-d H:i:s') !== $value || ($future && $date->getTimestamp() <= time())) api_fail(400, 'invalid_date', '时间无效，必须为 UTC YYYY-MM-DD HH:MM:SS');
    return $value;
}
function api_header(string $name): string {
    $key = 'HTTP_' . strtoupper(str_replace('-', '_', $name));
    $value = $_SERVER[$key] ?? ($name === 'Authorization' ? ($_SERVER['REDIRECT_HTTP_AUTHORIZATION'] ?? '') : '');
    return is_string($value) ? trim($value) : '';
}
function api_canonical_ip(string $value): ?string {
    if (!filter_var($value, FILTER_VALIDATE_IP)) return null;
    $bytes = inet_pton($value);
    return $bytes === false ? null : strtolower((string)inet_ntop($bytes));
}
function api_ip(): string {
    $remote = api_canonical_ip((string)($_SERVER['REMOTE_ADDR'] ?? '')) ?? '0.0.0.0';
    $trusted = array_values(array_filter(array_map(static fn($ip) => is_string($ip) ? api_canonical_ip($ip) : null, api_config()['trusted_proxies'] ?? [])));
    if (!in_array($remote, $trusted, true)) return $remote;
    $parts = explode(',', api_header('X-Forwarded-For'));
    if (count($parts) > 20) return $remote;
    $chain = [];
    foreach ($parts as $part) { $ip = api_canonical_ip(trim($part)); if ($ip === null) return $remote; $chain[] = $ip; }
    $chain[] = $remote;
    // Ignore attacker-supplied leftmost entries; walk only the configured proxy chain.
    for ($i = count($chain) - 1; $i >= 0; --$i) if (!in_array($chain[$i], $trusted, true)) return $chain[$i];
    return $remote;
}
function api_device_id(): string {
    $id = strtolower(api_header('X-Xingchen-Device'));
    if (!preg_match('/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/D', $id)) api_fail(400, 'device_id_required', '应用安装标识无效；请更新应用或重试');
    return $id;
}
function api_email(mixed $value): string {
    if (!is_string($value)) api_fail(400, 'invalid_email', '邮箱格式无效');
    $email = strtolower(trim($value));
    if (strlen($email) > 254 || !filter_var($email, FILTER_VALIDATE_EMAIL)) api_fail(400, 'invalid_email', '邮箱格式无效');
    return $email;
}
function api_uuid(): string {
    $b = random_bytes(16); $b[6] = chr((ord($b[6]) & 0x0f) | 0x40); $b[8] = chr((ord($b[8]) & 0x3f) | 0x80);
    $h = bin2hex($b); return substr($h, 0, 8).'-'.substr($h, 8, 4).'-'.substr($h, 12, 4).'-'.substr($h, 16, 4).'-'.substr($h, 20);
}
function api_user_agent(): string {
    $raw = (string)($_SERVER['HTTP_USER_AGENT'] ?? '');
    $safe = preg_replace('/[\x00-\x1F\x7F]/', '', $raw) ?? '';
    return mb_strcut(mb_convert_encoding($safe, 'UTF-8', 'UTF-8'), 0, 400, 'UTF-8');
}
function api_app_version(): string { return substr(preg_replace('/[^A-Za-z0-9._+-]/', '', api_header('X-Xingchen-App-Version')) ?? '', 0, 40); }
function api_android_api(): ?int { $value = filter_var(api_header('X-Xingchen-Android-API'), FILTER_VALIDATE_INT); return is_int($value) && $value > 0 && $value <= 999 ? $value : null; }
function api_retention_days(): int { return max(30, min(365, (int)(api_config()['risk_log_retention_days'] ?? 180))); }
function api_privacy_ack(array $body): void {
    $required = (string)(api_config()['privacy_version'] ?? '');
    if ($required === '' || ($body['privacy_version'] ?? null) !== $required) api_fail(428, 'privacy_ack_required', '请先阅读并确认数据与隐私说明后再继续');
}
function api_transaction(callable $work): mixed {
    $db = api_db();
    if ($db->inTransaction()) throw new LogicException('Nested security transaction');
    $db->beginTransaction();
    try { $result = $work(); $db->commit(); return $result; }
    catch (Throwable $error) { if ($db->inTransaction()) $db->rollBack(); throw $error; }
}
/** InnoDB row mutex, retained until the caller's transaction commits or rolls back. */
function api_lock(string $scope): void {
    $db = api_db();
    if (!$db->inTransaction()) throw new LogicException('Security lock requires a transaction');
    $key = hash('sha256', $scope);
    $sql = api_mysql()
        ? 'INSERT INTO security_locks(lock_key,touched_at) VALUES(?,?) ON DUPLICATE KEY UPDATE touched_at=VALUES(touched_at)'
        : 'INSERT INTO security_locks(lock_key,touched_at) VALUES(?,?) ON CONFLICT(lock_key) DO UPDATE SET touched_at=excluded.touched_at';
    $db->prepare($sql)->execute([$key, api_now()]);
    $q = $db->prepare('SELECT lock_key FROM security_locks WHERE lock_key=?'.api_for_update()); $q->execute([$key]); $q->fetchColumn();
}
/** Rolling quotas, serialized per hashed scope. Call inside a transaction and commit denied attempts too. */
function api_rate_consume(array $limits): void {
    $db = api_db(); $buckets = [];
    foreach ($limits as [$scope, $maximum, $seconds]) $buckets[hash('sha256', $scope.':window:'.$seconds)] = [$maximum, $seconds];
    ksort($buckets, SORT_STRING); // A consistent lock order avoids cross-scope deadlocks.
    foreach ($buckets as $key => $_) api_lock('rate:'.$key);
    foreach ($buckets as $key => [$maximum, $seconds]) {
        $q = $db->prepare('SELECT COUNT(*) FROM rate_limit_events WHERE bucket_key=? AND created_at>?');
        $q->execute([$key, api_after(-$seconds)]);
        if ((int)$q->fetchColumn() >= $maximum) api_fail(429, 'rate_limited', '请求过于频繁，请稍后重试');
    }
    $q = $db->prepare('INSERT INTO rate_limit_events(bucket_key,created_at) VALUES(?,?)');
    foreach ($buckets as $key => $_) $q->execute([$key, api_now()]);
}
function api_log_auth(?string $userId, string $email, string $action, string $outcome = 'success'): void {
    $q = api_db()->prepare('INSERT INTO auth_events(user_id,email_hash,action,outcome,request_ip,device_id,user_agent,app_version,android_api,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)');
    $q->execute([$userId, hash('sha256', strtolower($email)), $action, $outcome, api_ip(), api_device_id(), api_user_agent(), api_app_version(), api_android_api(), api_now()]);
}
function api_dynamic_setting(string $key, mixed $default): mixed {
    $q = api_db()->prepare('SELECT setting_value FROM app_settings WHERE setting_key=?'); $q->execute([$key]); $value = $q->fetchColumn();
    if ($value === false) return $default;
    return match($value) { 'true' => true, 'false' => false, default => $value };
}
function api_banned(?string $userId): bool {
    $sql = "SELECT 1 FROM bans WHERE revoked_at IS NULL AND (expires_at IS NULL OR expires_at>?) AND ((subject_type='ip' AND subject_value=?) OR (subject_type='device' AND subject_value=?)";
    $params = [api_now(), api_ip(), api_device_id()];
    if ($userId !== null) { $sql .= " OR (subject_type='account' AND subject_value=?)"; $params[] = $userId; }
    $q = api_db()->prepare($sql.') LIMIT 1'); $q->execute($params);
    return (bool)$q->fetchColumn();
}
function api_require_not_banned(?string $userId = null, string $status = 'active'): void {
    if ($status !== 'active' || api_banned($userId)) api_fail(403, 'network_access_blocked', '账号、网络或设备当前无法使用联网功能；本地离线功能仍可使用。');
}
/** Only logout skips the access check, so a blocked user can still revoke their own token. */
function api_auth(bool $required = true, bool $checkAccess = true): ?array {
    if (!preg_match('/^Bearer ([A-Za-z0-9_-]{43})$/D', api_header('Authorization'), $m)) {
        if ($required) api_fail(401, 'authentication_required', '请先登录');
        return null;
    }
    $q = api_db()->prepare('SELECT u.id,u.email,u.role,u.status,s.device_id FROM sessions s JOIN users u ON u.id=s.user_id WHERE s.token_hash=? AND s.expires_at>? LIMIT 1');
    $q->execute([hash('sha256', $m[1]), api_now()]); $user = $q->fetch(PDO::FETCH_ASSOC);
    if (!$user) api_fail(401, 'session_invalid', '登录状态已失效，请重新登录');
    if (!hash_equals((string)$user['device_id'], api_device_id())) api_fail(401, 'session_device_mismatch', '当前安装实例与登录会话不匹配，请重新登录');
    if ($checkAccess) api_require_not_banned((string)$user['id'], (string)$user['status']);
    return $user + ['token' => $m[1]];
}
function api_require_role(array $user, array $roles): void { if (!in_array($user['role'], $roles, true)) api_fail(403, 'forbidden', '权限不足'); }
function api_public_user(array $user): array { return array_intersect_key($user, array_flip(['id', 'email', 'role', 'created_at'])); }
