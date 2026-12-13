<?php
declare(strict_types=1);
require_once __DIR__.'/Core.php';
require_once __DIR__.'/Admin.php';

/** Default server AI only. Custom user endpoints/keys belong on the client, never in this proxy. */
const AI_CREDIT_LIMIT = 1000000000;
const AI_PRICE_LIMIT = 1000000;
const AI_REQUEST_LEASE_SECONDS = 180;
const AI_UPSTREAM_TIMEOUT_SECONDS = 45;
const AI_MAX_RESPONSE_BYTES = 262144;
const AI_MAX_TEXT_BYTES = 65536;

function api_ai_mysql_required(): void {
    if (!api_mysql()) api_fail(503, 'ai_database_required', 'AI 积分服务需要 MySQL/InnoDB');
}
function api_ai_uuid(mixed $value): string {
    if (!is_string($value) || !preg_match('/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/iD', $value)) api_fail(400, 'invalid_ai_id', 'AI 请求或模型编号必须为 UUID v4');
    return strtolower($value);
}
function api_ai_int(mixed $value, int $minimum, int $maximum, string $error = 'invalid_ai_credits'): int {
    if (!is_int($value) || $value < $minimum || $value > $maximum) api_fail(400, $error, '请使用允许范围内的整数');
    return $value;
}
function api_ai_fields(array $body, array $allowed): void {
    foreach ($body as $key => $_) if (!is_string($key) || !in_array($key, $allowed, true)) api_fail(400, 'invalid_ai_field', 'AI 请求包含不支持的字段');
}
function api_ai_settings_row(): array {
    $row = api_db()->query('SELECT daily_checkin_reward,default_model_id FROM ai_settings WHERE id=1')->fetch(PDO::FETCH_ASSOC);
    if (!$row) api_fail(503, 'ai_not_configured', 'AI 服务尚未初始化');
    return ['daily_checkin_reward' => (int)$row['daily_checkin_reward'], 'default_model_id' => $row['default_model_id']];
}
function api_ai_wallet_locked(string $userId): array {
    api_ai_mysql_required();
    if (!api_db()->inTransaction()) throw new LogicException('AI wallet requires a transaction');
    api_db()->prepare('INSERT INTO ai_credit_wallets(user_id,balance,reserved_credits,updated_at) VALUES(?,0,0,UTC_TIMESTAMP()) ON DUPLICATE KEY UPDATE user_id=VALUES(user_id)')->execute([$userId]);
    $q = api_db()->prepare('SELECT user_id,balance,reserved_credits FROM ai_credit_wallets WHERE user_id=? FOR UPDATE'); $q->execute([$userId]);
    $row = $q->fetch(PDO::FETCH_ASSOC);
    if (!$row) throw new LogicException('AI wallet missing');
    return ['user_id' => $userId, 'balance' => (int)$row['balance'], 'reserved_credits' => (int)$row['reserved_credits']];
}
function api_ai_wallet_write(array &$wallet, int $balance, int $reserved): void {
    if ($balance < 0 || $reserved < 0 || $balance + $reserved > AI_CREDIT_LIMIT) throw new LogicException('AI wallet invariant');
    if ($balance === $wallet['balance'] && $reserved === $wallet['reserved_credits']) return;
    $q = api_db()->prepare('UPDATE ai_credit_wallets SET balance=?,reserved_credits=?,updated_at=UTC_TIMESTAMP() WHERE user_id=? AND balance=? AND reserved_credits=?');
    $q->execute([$balance, $reserved, $wallet['user_id'], $wallet['balance'], $wallet['reserved_credits']]);
    if ($q->rowCount() !== 1) throw new LogicException('AI wallet concurrent mutation');
    $wallet['balance'] = $balance; $wallet['reserved_credits'] = $reserved;
}
/** Ledger has SQL UPDATE/DELETE guards too; no caller is allowed to rewrite historical entries. */
function api_ai_ledger_append(array $wallet, string $kind, string $operationId, int $delta, ?string $actorId = null, ?string $reason = null): void {
    api_db()->prepare('INSERT INTO ai_credit_ledger(user_id,kind,operation_id,delta,balance_after,actor_id,reason,created_at) VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP())')
        ->execute([$wallet['user_id'], $kind, $operationId, $delta, $wallet['balance'], $actorId, $reason]);
}
function api_ai_request_locked(string $userId, string $requestId): ?array {
    $q = api_db()->prepare('SELECT *,lease_expires_at<=UTC_TIMESTAMP() AS lease_expired FROM ai_requests WHERE user_id=? AND request_id=? FOR UPDATE'); $q->execute([$userId, $requestId]);
    $row = $q->fetch(PDO::FETCH_ASSOC);
    return $row ?: null;
}
function api_ai_request_view(array $row, array $wallet, bool $replayed = true): array {
    return [
        'request_id' => $row['request_id'], 'model_id' => $row['model_id'], 'status' => $row['status'],
        'price_credits' => (int)$row['price_credits'], 'price_unit' => 'request',
        'credits_consumed' => $row['status'] === 'succeeded' ? (int)$row['price_credits'] : 0,
        'request_reserved_credits' => in_array($row['status'], ['reserved', 'running'], true) ? (int)$row['price_credits'] : 0,
        'balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits'],
        'failure_code' => $row['failure_code'], 'replayed' => $replayed, 'result_retained' => false,
    ];
}
function api_ai_refund_locked(array &$wallet, array $row, string $failure): array {
    if (!in_array($row['status'], ['reserved', 'running'], true)) return $row;
    $price = (int)$row['price_credits'];
    if ($wallet['reserved_credits'] < $price) throw new LogicException('AI reserve invariant');
    api_ai_wallet_write($wallet, $wallet['balance'] + $price, $wallet['reserved_credits'] - $price);
    api_db()->prepare("UPDATE ai_requests SET status='refunded',failure_code=?,claim_hash=NULL,finished_at=UTC_TIMESTAMP() WHERE user_id=? AND request_id=?")
        ->execute([$failure, $wallet['user_id'], $row['request_id']]);
    api_ai_ledger_append($wallet, 'refund', $row['request_id'], $price, null, $failure);
    $row['status'] = 'refunded'; $row['failure_code'] = $failure; $row['claim_hash'] = null;
    return $row;
}
/** Wallet is locked first everywhere. Late workers may neither charge nor deliver after refund. */
function api_ai_reconcile_wallet_locked(array &$wallet, int $limit = 20): int {
    $limit = max(1, min(100, $limit));
    $q = api_db()->prepare("SELECT * FROM ai_requests WHERE user_id=? AND status IN ('reserved','running') AND lease_expires_at<=UTC_TIMESTAMP() ORDER BY request_id LIMIT {$limit} FOR UPDATE");
    $q->execute([$wallet['user_id']]); $rows = $q->fetchAll(PDO::FETCH_ASSOC);
    foreach ($rows as $row) api_ai_refund_locked($wallet, $row, 'expired');
    return count($rows);
}
function api_ai_credit_summary(): array {
    return api_transaction(function () {
        $user = api_auth(); $wallet = api_ai_wallet_locked((string)$user['id']); api_ai_reconcile_wallet_locked($wallet);
        $settings = api_ai_settings_row(); $date = (string)api_db()->query('SELECT UTC_DATE()')->fetchColumn();
        $q = api_db()->prepare('SELECT reward_credits FROM ai_daily_checkins WHERE user_id=? AND checkin_date=?'); $q->execute([$user['id'], $date]); $reward = $q->fetchColumn();
        return ['balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits'], 'server_date_utc' => $date,
            'checkin_timezone' => 'UTC', 'checkin_reward' => $settings['daily_checkin_reward'], 'checked_in_today' => $reward !== false,
            'today_reward_credits' => $reward === false ? null : (int)$reward];
    });
}
function api_ai_checkin(array $body = []): array {
    api_ai_fields($body, []); // A date, reward or balance supplied by a client is never accepted.
    return api_transaction(function () {
        $user = api_auth(); $wallet = api_ai_wallet_locked((string)$user['id']); api_ai_reconcile_wallet_locked($wallet);
        $date = (string)api_db()->query('SELECT UTC_DATE()')->fetchColumn();
        $q = api_db()->prepare('SELECT reward_credits FROM ai_daily_checkins WHERE user_id=? AND checkin_date=? FOR UPDATE'); $q->execute([$user['id'], $date]); $existing = $q->fetchColumn();
        if ($existing !== false) return ['balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits'], 'server_date_utc' => $date, 'reward_credits' => (int)$existing, 'credited' => false];
        $reward = api_ai_settings_row()['daily_checkin_reward'];
        if ($wallet['balance'] + $wallet['reserved_credits'] + $reward > AI_CREDIT_LIMIT) api_fail(409, 'ai_balance_limit', '积分余额已达上限，请使用后再签到');
        api_ai_wallet_write($wallet, $wallet['balance'] + $reward, $wallet['reserved_credits']);
        api_db()->prepare('INSERT INTO ai_daily_checkins(user_id,checkin_date,reward_credits,created_at) VALUES(?,?,?,UTC_TIMESTAMP())')->execute([$user['id'], $date, $reward]);
        api_ai_ledger_append($wallet, 'checkin', $date, $reward, null, 'daily_checkin_utc');
        return ['balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits'], 'server_date_utc' => $date, 'reward_credits' => $reward, 'credited' => true];
    });
}
function api_ai_credit_history(): array {
    $user = api_auth(); $before = $_GET['before'] ?? null; $params = [$user['id']];
    $sql = 'SELECT id,kind,operation_id,delta,balance_after,reason,created_at FROM ai_credit_ledger WHERE user_id=?';
    if ($before !== null) {
        if (!is_string($before) || !preg_match('/^[1-9][0-9]{0,17}$/D', $before)) api_fail(400, 'invalid_ai_cursor', '积分记录游标无效');
        $sql .= ' AND id<?'; $params[] = $before;
    }
    $q = api_db()->prepare($sql.' ORDER BY id DESC LIMIT 100'); $q->execute($params); $entries = $q->fetchAll(PDO::FETCH_ASSOC);
    foreach ($entries as &$entry) { $entry['id'] = (string)$entry['id']; $entry['delta'] = (int)$entry['delta']; $entry['balance_after'] = (int)$entry['balance_after']; } unset($entry);
    return ['entries' => $entries, 'next_before' => count($entries) === 100 ? $entries[99]['id'] : null];
}
function api_ai_messages(mixed $input): array {
    if (!is_array($input) || !array_is_list($input) || count($input) < 1 || count($input) > 32) api_fail(400, 'invalid_ai_messages', 'AI 对话需要 1 至 32 条纯文字消息');
    $messages = []; $bytes = 0; $hasUser = false;
    foreach ($input as $index => $raw) {
        $raw = $raw instanceof stdClass ? (array)$raw : $raw;
        if (!is_array($raw)) api_fail(400, 'invalid_ai_messages', 'AI 消息格式无效');
        api_ai_fields($raw, ['role', 'content']);
        $role = api_enum($raw['role'] ?? null, ['system', 'user', 'assistant'], 'invalid_ai_role');
        if ($role === 'system' && $index !== 0) api_fail(400, 'invalid_ai_messages', '系统消息只能出现在首条');
        $text = $raw['content'] ?? null;
        if (!is_string($text) || !mb_check_encoding($text, 'UTF-8') || trim($text) === '') api_fail(400, 'invalid_ai_messages', 'AI 消息内容必须为非空 UTF-8 文字');
        $bytes += strlen($text);
        if ($bytes > 12000) api_fail(413, 'ai_input_too_large', '本次 AI 对话文字最多 12000 字节');
        if ($role === 'user') $hasUser = true;
        $messages[] = ['role' => $role, 'content' => $text];
    }
    if (!$hasUser) api_fail(400, 'invalid_ai_messages', 'AI 对话至少需要一条用户消息');
    return $messages;
}
function api_ai_model_public(array $model): array {
    return ['id' => $model['id'], 'name' => $model['name'], 'protocol' => $model['protocol'],
        'price_credits' => (int)$model['price_credits'], 'price_unit' => 'request', 'max_output_tokens' => (int)$model['max_output_tokens']];
}
function api_ai_models(): array {
    api_auth(); $settings = api_ai_settings_row();
    $models = (api_config()['ai_enabled'] ?? false) === true
        ? api_db()->query('SELECT id,name,protocol,price_credits,max_output_tokens FROM ai_models WHERE enabled=1 AND retired_at IS NULL ORDER BY name,id')->fetchAll(PDO::FETCH_ASSOC) : [];
    $public = array_map('api_ai_model_public', $models); $ids = array_column($public, 'id');
    return ['models' => $public, 'gateway_enabled' => (api_config()['ai_enabled'] ?? false) === true,
        'default_model_id' => in_array($settings['default_model_id'], $ids, true) ? $settings['default_model_id'] : null, 'price_unit' => 'request'];
}
/** Private service operation; returns the model snapshot only to the dispatching PHP worker. */
function api_ai_reserve(array $body): array {
    api_ai_fields($body, ['request_id', 'model_id', 'messages']);
    $requestId = api_ai_uuid($body['request_id'] ?? null); $modelId = api_ai_uuid($body['model_id'] ?? null); $messages = api_ai_messages($body['messages'] ?? null);
    $hash = hash('sha256', json_encode(['model_id' => $modelId, 'messages' => $messages], JSON_THROW_ON_ERROR | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    return api_transaction(function () use ($requestId, $modelId, $messages, $hash) {
        $user = api_auth(); $wallet = api_ai_wallet_locked((string)$user['id']); api_ai_reconcile_wallet_locked($wallet);
        $old = api_ai_request_locked((string)$user['id'], $requestId);
        if ($old) {
            if (!hash_equals((string)$old['input_hash'], $hash) || $old['model_id'] !== $modelId) api_fail(409, 'ai_idempotency_conflict', '同一请求编号不能用于不同模型或对话');
            if ((bool)$old['lease_expired']) $old = api_ai_refund_locked($wallet, $old, 'expired');
            return ['dispatch' => false, 'response' => api_ai_request_view($old, $wallet)];
        }
        if ((api_config()['ai_enabled'] ?? false) !== true) api_fail(503, 'ai_disabled', '默认 AI 服务暂未开放');
        api_rate_consume([['ai-generate:account:'.$user['id'], 30, 3600], ['ai-generate:ip:'.api_ip(), 120, 3600]]);
        $q = api_db()->prepare('SELECT * FROM ai_models WHERE id=? AND enabled=1 AND retired_at IS NULL'); $q->execute([$modelId]); $model = $q->fetch(PDO::FETCH_ASSOC);
        if (!$model) api_fail(404, 'ai_model_unavailable', 'AI 模型当前不可用');
        $price = (int)$model['price_credits'];
        if ($price < 0 || $price > AI_PRICE_LIMIT) throw new LogicException('AI model price invariant');
        if ($wallet['balance'] < $price) api_fail(402, 'ai_insufficient_credits', '积分不足，请先签到或选择其他模型');
        api_ai_wallet_write($wallet, $wallet['balance'] - $price, $wallet['reserved_credits'] + $price);
        api_db()->prepare("INSERT INTO ai_requests(user_id,request_id,model_id,model_revision,input_hash,price_credits,status,created_at,lease_expires_at) VALUES(?,?,?,?,?,?,'reserved',UTC_TIMESTAMP(),DATE_ADD(UTC_TIMESTAMP(),INTERVAL 180 SECOND))")
            ->execute([$user['id'], $requestId, $modelId, $model['revision'], $hash, $price]);
        api_ai_ledger_append($wallet, 'reserve', $requestId, -$price, null, 'fixed_request_price');
        $row = api_ai_request_locked((string)$user['id'], $requestId);
        return ['dispatch' => true, 'user_id' => $user['id'], 'request_id' => $requestId, 'model' => $model, 'messages' => $messages, 'response' => api_ai_request_view($row, $wallet, false)];
    });
}
function api_ai_claim(string $userId, string $requestId): ?string {
    return api_transaction(function () use ($userId, $requestId) {
        $wallet = api_ai_wallet_locked($userId); api_ai_reconcile_wallet_locked($wallet); $row = api_ai_request_locked($userId, $requestId);
        if (!$row || $row['status'] !== 'reserved') return null;
        if ((bool)$row['lease_expired']) { api_ai_refund_locked($wallet, $row, 'expired'); return null; }
        $claim = bin2hex(random_bytes(32));
        api_db()->prepare("UPDATE ai_requests SET status='running',claim_hash=? WHERE user_id=? AND request_id=?")->execute([hash('sha256', $claim), $userId, $requestId]);
        return $claim;
    });
}
function api_ai_finish(string $userId, string $requestId, string $claim, bool $success): array {
    return api_transaction(function () use ($userId, $requestId, $claim, $success) {
        $wallet = api_ai_wallet_locked($userId); api_ai_reconcile_wallet_locked($wallet); $row = api_ai_request_locked($userId, $requestId);
        if (!$row) throw new LogicException('AI request missing');
        if ($row['status'] !== 'running') return api_ai_request_view($row, $wallet, false);
        if ((bool)$row['lease_expired']) return api_ai_request_view(api_ai_refund_locked($wallet, $row, 'expired'), $wallet, false);
        if (!is_string($row['claim_hash']) || !hash_equals($row['claim_hash'], hash('sha256', $claim))) throw new LogicException('AI claim mismatch');
        if (!$success) $row = api_ai_refund_locked($wallet, $row, 'upstream_failed');
        else {
            $price = (int)$row['price_credits'];
            if ($wallet['reserved_credits'] < $price) throw new LogicException('AI reserve invariant');
            api_ai_wallet_write($wallet, $wallet['balance'], $wallet['reserved_credits'] - $price);
            api_db()->prepare("UPDATE ai_requests SET status='succeeded',claim_hash=NULL,finished_at=UTC_TIMESTAMP() WHERE user_id=? AND request_id=?")->execute([$userId, $requestId]);
            $row['status'] = 'succeeded';
        }
        return api_ai_request_view($row, $wallet, false);
    });
}
function api_ai_request_status(string $requestId): array {
    $requestId = api_ai_uuid($requestId);
    return api_transaction(function () use ($requestId) {
        $user = api_auth(); $wallet = api_ai_wallet_locked((string)$user['id']); api_ai_reconcile_wallet_locked($wallet); $row = api_ai_request_locked((string)$user['id'], $requestId);
        if (!$row) api_fail(404, 'ai_request_not_found', 'AI 请求不存在');
        if ((bool)$row['lease_expired']) $row = api_ai_refund_locked($wallet, $row, 'expired');
        return api_ai_request_view($row, $wallet);
    });
}
function api_ai_result_text(mixed $text): string {
    if (!is_string($text) || !mb_check_encoding($text, 'UTF-8') || trim($text) === '' || strlen($text) > AI_MAX_TEXT_BYTES || mb_strlen($text, 'UTF-8') > 32768) throw new RuntimeException('Invalid AI text');
    return $text;
}
/** $transport is an internal test seam, never a request field or a persisted PHP callback. */
function api_ai_generate(array $body, ?callable $transport = null): array {
    $reserved = api_ai_reserve($body);
    if (!$reserved['dispatch']) return $reserved['response'];
    $claim = api_ai_claim($reserved['user_id'], $reserved['request_id']);
    if ($claim === null) return api_ai_request_status($reserved['request_id']);
    try { $text = api_ai_result_text(($transport ?? 'api_ai_upstream')($reserved['model'], $reserved['messages'])); }
    catch (Throwable $error) {
        // No provider exception/body/URL/key is logged or returned. Failure refunds are committed atomically.
        $result = api_ai_finish($reserved['user_id'], $reserved['request_id'], $claim, false);
        $result['message'] = 'AI 服务未能完成本次请求，预留积分已退回；请使用新的请求编号重试。';
        return $result;
    }
    $result = api_ai_finish($reserved['user_id'], $reserved['request_id'], $claim, true);
    if ($result['status'] === 'succeeded') $result['text'] = $text;
    else $result['message'] = '本次请求状态未能及时确认，预留积分已退回，结果未交付。';
    return $result;
}
/** CLI cron entry; safe to run concurrently. User summary/checkin/reserve also recover own expired rows. */
function api_ai_reconcile_expired(int $limit = 100): int {
    if (PHP_SAPI !== 'cli') throw new LogicException('AI reconciliation requires CLI');
    api_ai_mysql_required(); $limit = max(1, min(500, $limit));
    $rows = api_db()->query("SELECT user_id,request_id FROM ai_requests WHERE status IN ('reserved','running') AND lease_expires_at<=UTC_TIMESTAMP() ORDER BY lease_expires_at LIMIT {$limit}")->fetchAll(PDO::FETCH_ASSOC);
    $count = 0;
    foreach ($rows as $candidate) {
        $count += api_transaction(function () use ($candidate) {
            $wallet = api_ai_wallet_locked($candidate['user_id']);
            $q = api_db()->prepare("SELECT * FROM ai_requests WHERE user_id=? AND request_id=? AND status IN ('reserved','running') AND lease_expires_at<=UTC_TIMESTAMP() FOR UPDATE");
            $q->execute([$candidate['user_id'], $candidate['request_id']]); $row = $q->fetch(PDO::FETCH_ASSOC);
            if (!$row) return 0;
            api_ai_refund_locked($wallet, $row, 'expired'); return 1;
        });
    }
    return $count;
}

/** Only env:NAME aliases are accepted; config.php and the environment live outside document root. */
function api_ai_secret_reference(mixed $alias): string {
    if (!is_string($alias) || !preg_match('/^[A-Za-z][A-Za-z0-9_]{0,63}$/D', $alias)) api_fail(400, 'invalid_ai_secret_alias', 'AI 服务密钥别名无效');
    $reference = (api_config()['ai_provider_keys'] ?? [])[$alias] ?? null;
    if (!is_string($reference) || !preg_match('/^env:[A-Z][A-Z0-9_]{0,127}$/D', $reference)) api_fail(400, 'invalid_ai_secret_alias', '此密钥别名未在服务器配置');
    return $reference;
}
function api_ai_secret(string $alias): string {
    $reference = api_ai_secret_reference($alias); $value = getenv(substr($reference, 4));
    if (!is_string($value) || $value === '' || strlen($value) > 8192 || preg_match('/[\x00-\x20\x7f]/', $value)) throw new RuntimeException('AI key unavailable');
    return $value;
}
function api_ai_base_url(mixed $input): string {
    if (!is_string($input) || strlen($input) > 1000 || preg_match('/[^\x21-\x7e]/', $input)) api_fail(400, 'invalid_ai_upstream', 'AI 服务地址无效');
    $parts = parse_url($input);
    if (!is_array($parts) || ($parts['scheme'] ?? '') !== 'https' || isset($parts['user']) || isset($parts['pass']) || isset($parts['query']) || isset($parts['fragment']) || (isset($parts['port']) && $parts['port'] !== 443)) api_fail(400, 'invalid_ai_upstream', 'AI 服务仅允许无凭据、无查询参数的 HTTPS 443 地址');
    $host = strtolower((string)($parts['host'] ?? '')); $path = (string)($parts['path'] ?? '');
    if (!preg_match('/^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}$/D', $host)
        || preg_match('/(?:^|\/)\.{1,2}(?:\/|$)/', $path) || !preg_match('~^(?:/[A-Za-z0-9._\~-]+)*/?$~D', $path)) api_fail(400, 'invalid_ai_upstream', 'AI 服务域名或基础路径无效');
    $allowed = api_config()['ai_allowed_upstream_hosts'] ?? [];
    if (!is_array($allowed) || !in_array($host, $allowed, true)) api_fail(400, 'ai_upstream_denied', 'AI 服务域名未列入服务器允许列表');
    return 'https://'.$host.rtrim($path, '/');
}
function api_ai_model_input(array $body, ?array $old = null): array {
    api_ai_fields($body, ['name', 'protocol', 'base_url', 'provider_model', 'secret_alias', 'price_credits', 'max_output_tokens', 'enabled']);
    $value = array_replace($old ?? [], $body);
    $value['name'] = api_text($value['name'] ?? null, 80, 'invalid_ai_model');
    $value['protocol'] = api_enum($value['protocol'] ?? null, ['openai_chat', 'openai_responses', 'anthropic', 'gemini'], 'invalid_ai_protocol');
    $value['base_url'] = api_ai_base_url($value['base_url'] ?? null);
    $provider = $value['provider_model'] ?? null;
    if (!is_string($provider) || !preg_match('~^[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}$~D', $provider)) api_fail(400, 'invalid_ai_model', '上游模型名称无效');
    $value['provider_model'] = $provider; api_ai_secret_reference($value['secret_alias'] ?? null);
    $value['price_credits'] = api_ai_int($value['price_credits'] ?? null, 0, AI_PRICE_LIMIT);
    $value['max_output_tokens'] = api_ai_int($value['max_output_tokens'] ?? 1024, 1, 4096, 'invalid_ai_output_limit');
    if (!is_bool($value['enabled'] ?? false)) api_fail(400, 'invalid_ai_model', '模型启用选项无效');
    $value['enabled'] = $value['enabled'] ?? false;
    return array_intersect_key($value, array_flip(['name', 'protocol', 'base_url', 'provider_model', 'secret_alias', 'price_credits', 'max_output_tokens', 'enabled']));
}
function api_ai_model_admin(array $model, string $role): array {
    $public = api_ai_model_public($model) + ['enabled' => (bool)$model['enabled'], 'revision' => (int)$model['revision'], 'retired_at' => $model['retired_at']];
    if ($role === 'developer') $public += ['base_url' => $model['base_url'], 'provider_model' => $model['provider_model'], 'secret_alias' => $model['secret_alias']];
    return $public;
}
function api_ai_admin_models(): array {
    $actor = api_auth(); api_require_role($actor, ['admin', 'developer']);
    $rows = api_db()->query('SELECT * FROM ai_models ORDER BY created_at DESC,id')->fetchAll(PDO::FETCH_ASSOC);
    return ['models' => array_map(static fn(array $row): array => api_ai_model_admin($row, $actor['role']), $rows)];
}
function api_ai_model_create(array $body): array {
    return api_privileged_action('ai_model_create', 'ai_model', 'new', function (array $actor) use ($body) {
        api_require_role($actor, ['developer']); $model = api_ai_model_input($body); $id = api_uuid();
        api_db()->prepare('INSERT INTO ai_models(id,name,protocol,base_url,provider_model,secret_alias,price_credits,max_output_tokens,enabled,created_by,updated_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,UTC_TIMESTAMP(),UTC_TIMESTAMP())')
            ->execute([$id, $model['name'], $model['protocol'], $model['base_url'], $model['provider_model'], $model['secret_alias'], $model['price_credits'], $model['max_output_tokens'], $model['enabled'] ? 1 : 0, $actor['id'], $actor['id']]);
        // Audit allowlisted metadata only: never URLs, aliases, credentials or message content.
        return ['audit_target' => $id, 'audit_details' => ['protocol' => $model['protocol'], 'price_credits' => $model['price_credits'], 'enabled' => $model['enabled']], 'response' => ['id' => $id]];
    });
}
function api_ai_model_update(string $id, array $body): array {
    $id = api_ai_uuid($id);
    return api_privileged_action('ai_model_update', 'ai_model', $id, function (array $actor) use ($id, $body) {
        if ($actor['role'] === 'admin') {
            api_ai_fields($body, ['name', 'enabled']);
            $q = api_db()->prepare('SELECT name,enabled FROM ai_models WHERE id=? AND retired_at IS NULL FOR UPDATE'); $q->execute([$id]); $old = $q->fetch(PDO::FETCH_ASSOC);
            if (!$old) api_fail(404, 'ai_model_unavailable', 'AI 模型不存在或已下线');
            $name = array_key_exists('name', $body) ? api_text($body['name'], 80, 'invalid_ai_model') : $old['name'];
            if (array_key_exists('enabled', $body) && !is_bool($body['enabled'])) api_fail(400, 'invalid_ai_model', '模型启用选项无效');
            $enabled = $body['enabled'] ?? (bool)$old['enabled'];
            // Disabling a broken provider must remain possible after a key/allowlist is removed.
            api_db()->prepare('UPDATE ai_models SET name=?,enabled=?,revision=revision+1,updated_by=?,updated_at=UTC_TIMESTAMP() WHERE id=?')->execute([$name, $enabled ? 1 : 0, $actor['id'], $id]);
            return ['audit_details' => ['fields' => array_keys($body), 'enabled' => $enabled]];
        }
        $q = api_db()->prepare('SELECT * FROM ai_models WHERE id=? AND retired_at IS NULL FOR UPDATE'); $q->execute([$id]); $old = $q->fetch(PDO::FETCH_ASSOC);
        if (!$old) api_fail(404, 'ai_model_unavailable', 'AI 模型不存在或已下线');
        $old['enabled'] = (bool)$old['enabled']; $old['price_credits'] = (int)$old['price_credits']; $old['max_output_tokens'] = (int)$old['max_output_tokens'];
        $model = api_ai_model_input($body, $old);
        api_db()->prepare('UPDATE ai_models SET name=?,protocol=?,base_url=?,provider_model=?,secret_alias=?,price_credits=?,max_output_tokens=?,enabled=?,revision=revision+1,updated_by=?,updated_at=UTC_TIMESTAMP() WHERE id=?')
            ->execute([$model['name'], $model['protocol'], $model['base_url'], $model['provider_model'], $model['secret_alias'], $model['price_credits'], $model['max_output_tokens'], $model['enabled'] ? 1 : 0, $actor['id'], $id]);
        return ['audit_details' => ['fields' => array_keys($body), 'price_credits' => $model['price_credits'], 'enabled' => $model['enabled']]];
    });
}
function api_ai_model_retire(string $id): array {
    $id = api_ai_uuid($id);
    return api_privileged_action('ai_model_retire', 'ai_model', $id, function (array $actor) use ($id) {
        api_require_role($actor, ['developer']);
        $q = api_db()->prepare('SELECT id FROM ai_models WHERE id=? FOR UPDATE'); $q->execute([$id]);
        if (!$q->fetchColumn()) api_fail(404, 'ai_model_unavailable', 'AI 模型不存在');
        api_db()->prepare('UPDATE ai_models SET enabled=0,retired_at=COALESCE(retired_at,UTC_TIMESTAMP()),revision=revision+1,updated_by=?,updated_at=UTC_TIMESTAMP() WHERE id=?')->execute([$actor['id'], $id]);
        api_db()->prepare('UPDATE ai_settings SET default_model_id=NULL,updated_by=?,updated_at=UTC_TIMESTAMP() WHERE default_model_id=?')->execute([$actor['id'], $id]);
        return [];
    });
}
function api_ai_settings_admin(): array {
    $actor = api_auth(); api_require_role($actor, ['admin', 'developer']);
    return api_ai_settings_row() + ['gateway_enabled' => (api_config()['ai_enabled'] ?? false) === true, 'price_unit' => 'request'];
}
function api_ai_settings_update(array $body): array {
    return api_privileged_action('ai_settings_update', 'ai_setting', 'default', function (array $actor) use ($body) {
        api_require_role($actor, ['developer']); api_ai_fields($body, ['daily_checkin_reward', 'default_model_id']);
        $old = api_ai_settings_row(); $reward = api_ai_int($body['daily_checkin_reward'] ?? $old['daily_checkin_reward'], 0, AI_PRICE_LIMIT);
        $default = array_key_exists('default_model_id', $body) ? $body['default_model_id'] : $old['default_model_id'];
        if ($default !== null) {
            $default = api_ai_uuid($default); $q = api_db()->prepare('SELECT id FROM ai_models WHERE id=? AND enabled=1 AND retired_at IS NULL'); $q->execute([$default]);
            if (!$q->fetchColumn()) api_fail(400, 'ai_model_unavailable', '默认 AI 模型必须已启用');
        }
        api_db()->prepare('UPDATE ai_settings SET daily_checkin_reward=?,default_model_id=?,updated_by=?,updated_at=UTC_TIMESTAMP() WHERE id=1')->execute([$reward, $default, $actor['id']]);
        return ['audit_details' => ['daily_checkin_reward' => $reward, 'default_model_id' => $default], 'response' => ['daily_checkin_reward' => $reward, 'default_model_id' => $default]];
    });
}
function api_ai_user_credits(string $targetId): array {
    $targetId = api_ai_uuid($targetId);
    return api_privileged_action('ai_credit_view', 'user', $targetId, function (array $actor) use ($targetId) {
        api_require_role($actor, ['developer']); api_target_user($targetId);
        $wallet = api_ai_wallet_locked($targetId); api_ai_reconcile_wallet_locked($wallet);
        return ['response' => ['user_id' => $targetId, 'balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits']]];
    });
}
function api_ai_adjust_credits(string $targetId, array $body): array {
    $targetId = api_ai_uuid($targetId);
    return api_privileged_action('ai_credit_adjustment', 'user', $targetId, function (array $actor) use ($targetId, $body) {
        api_require_role($actor, ['developer']); api_ai_fields($body, ['request_id', 'delta', 'reason']);
        $requestId = api_ai_uuid($body['request_id'] ?? null); $delta = api_ai_int($body['delta'] ?? null, -AI_CREDIT_LIMIT, AI_CREDIT_LIMIT); $reason = api_text($body['reason'] ?? null, 500, 'invalid_ai_reason');
        if ($delta === 0) api_fail(400, 'invalid_ai_credits', '调整积分不能为零');
        api_target_user($targetId); $wallet = api_ai_wallet_locked($targetId); api_ai_reconcile_wallet_locked($wallet);
        $q = api_db()->prepare("SELECT delta,actor_id,reason FROM ai_credit_ledger WHERE user_id=? AND kind='adjustment' AND operation_id=? FOR UPDATE"); $q->execute([$targetId, $requestId]); $old = $q->fetch(PDO::FETCH_ASSOC);
        if ($old) {
            if ((int)$old['delta'] !== $delta || $old['actor_id'] !== $actor['id'] || $old['reason'] !== $reason) api_fail(409, 'ai_idempotency_conflict', '同一调整编号不能用于不同操作');
            return ['audit_details' => ['request_id' => $requestId, 'delta' => $delta, 'replayed' => true], 'response' => ['balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits'], 'replayed' => true]];
        }
        if ($wallet['balance'] + $delta < 0) api_fail(409, 'ai_insufficient_credits', '调整后可用积分不能为负数');
        if ($wallet['balance'] + $wallet['reserved_credits'] + $delta > AI_CREDIT_LIMIT) api_fail(409, 'ai_balance_limit', '调整后积分超过上限');
        api_ai_wallet_write($wallet, $wallet['balance'] + $delta, $wallet['reserved_credits']); api_ai_ledger_append($wallet, 'adjustment', $requestId, $delta, $actor['id'], $reason);
        return ['audit_details' => ['request_id' => $requestId, 'delta' => $delta, 'balance_after' => $wallet['balance']], 'response' => ['balance' => $wallet['balance'], 'reserved_credits' => $wallet['reserved_credits'], 'replayed' => false]];
    });
}

/** Exact-host allowlist, no IP literals, no redirects or proxy inheritance, and DNS addresses pinned. */
function api_ai_ip_in_cidr(string $ip, string $network, int $bits): bool {
    $a = inet_pton($ip); $b = inet_pton($network);
    if ($a === false || $b === false || strlen($a) !== strlen($b)) return false;
    $whole = intdiv($bits, 8); $tail = $bits % 8;
    return substr($a, 0, $whole) === substr($b, 0, $whole) && ($tail === 0 || ((ord($a[$whole]) ^ ord($b[$whole])) & (0xff << (8 - $tail))) === 0);
}
function api_ai_public_ip(string $ip): bool {
    if (filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_IPV4)) {
        foreach ([['0.0.0.0',8],['10.0.0.0',8],['100.64.0.0',10],['127.0.0.0',8],['169.254.0.0',16],['172.16.0.0',12],['192.0.0.0',24],['192.0.2.0',24],['192.88.99.0',24],['192.168.0.0',16],['198.18.0.0',15],['198.51.100.0',24],['203.0.113.0',24],['224.0.0.0',4],['240.0.0.0',4]] as [$network, $bits]) if (api_ai_ip_in_cidr($ip, $network, $bits)) return false;
        return true;
    }
    if (!filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_IPV6) || !api_ai_ip_in_cidr($ip, '2000::', 3)) return false;
    foreach ([['2001::',23],['2001:db8::',32],['2002::',16],['3fff::',20]] as [$network, $bits]) if (api_ai_ip_in_cidr($ip, $network, $bits)) return false;
    return true;
}
/** Resolver seam supports deterministic DNS-rebinding tests without any network calls. */
function api_ai_resolve_public(string $host, ?callable $resolver = null): string {
    $records = $resolver ? $resolver($host) : @dns_get_record($host, DNS_A | DNS_AAAA);
    if (!is_array($records)) throw new RuntimeException('AI DNS unavailable');
    $addresses = [];
    foreach ($records as $record) {
        if (!is_array($record)) continue;
        $ip = $record['ip'] ?? $record['ipv6'] ?? null;
        if ($ip === null) continue;
        if (!is_string($ip) || !api_ai_public_ip($ip)) throw new RuntimeException('AI DNS target denied');
        $addresses[] = $ip;
    }
    if ($addresses === []) throw new RuntimeException('AI DNS empty');
    return $addresses[0];
}
/** Build exactly four bounded, non-streaming text protocols; input cannot set headers or a URL. */
function api_ai_provider_request(array $model, array $messages): array {
    $base = api_ai_base_url($model['base_url']); $name = $model['provider_model']; $max = (int)$model['max_output_tokens'];
    if ($max < 1 || $max > 4096) throw new RuntimeException('AI output configuration invalid');
    $system = ''; $conversation = [];
    foreach ($messages as $message) { if ($message['role'] === 'system') $system = $message['content']; else $conversation[] = $message; }
    switch ($model['protocol']) {
        case 'openai_chat': $path = '/chat/completions'; $body = ['model' => $name, 'messages' => $messages, 'max_tokens' => $max, 'stream' => false]; break;
        case 'openai_responses': $path = '/responses'; $body = ['model' => $name, 'input' => $messages, 'max_output_tokens' => $max, 'stream' => false, 'store' => false]; break;
        case 'anthropic':
            $path = '/messages'; $body = ['model' => $name, 'messages' => $conversation, 'max_tokens' => $max, 'stream' => false];
            if ($system !== '') $body['system'] = $system;
            break;
        case 'gemini':
            $path = '/models/'.rawurlencode($name).':generateContent'; $contents = [];
            foreach ($conversation as $message) $contents[] = ['role' => $message['role'] === 'assistant' ? 'model' : 'user', 'parts' => [['text' => $message['content']]]];
            $body = ['contents' => $contents, 'generationConfig' => ['maxOutputTokens' => $max]];
            if ($system !== '') $body['systemInstruction'] = ['parts' => [['text' => $system]]];
            break;
        default: throw new RuntimeException('AI protocol unsupported');
    }
    return ['url' => $base.$path, 'body' => $body];
}
function api_ai_provider_text(string $protocol, array $root): string {
    if (isset($root['error']) || ($root['type'] ?? null) === 'error' || in_array($root['status'] ?? null, ['failed', 'cancelled'], true)) throw new RuntimeException('AI provider reported failure');
    $parts = [];
    switch ($protocol) {
        case 'openai_chat':
            $value = $root['choices'][0]['message']['content'] ?? null;
            if (is_string($value)) $parts[] = $value;
            elseif (is_array($value)) foreach ($value as $part) if (is_array($part) && ($part['type'] ?? '') === 'text' && is_string($part['text'] ?? null)) $parts[] = $part['text'];
            break;
        case 'openai_responses':
            foreach (($root['output'] ?? []) as $item) if (is_array($item) && ($item['type'] ?? '') === 'message') foreach (($item['content'] ?? []) as $part) if (is_array($part) && ($part['type'] ?? '') === 'output_text' && is_string($part['text'] ?? null)) $parts[] = $part['text'];
            break;
        case 'anthropic': foreach (($root['content'] ?? []) as $part) if (is_array($part) && ($part['type'] ?? '') === 'text' && is_string($part['text'] ?? null)) $parts[] = $part['text']; break;
        case 'gemini': foreach (($root['candidates'][0]['content']['parts'] ?? []) as $part) if (is_array($part) && ($part['thought'] ?? false) !== true && is_string($part['text'] ?? null)) $parts[] = $part['text']; break;
        default: throw new RuntimeException('AI protocol unsupported');
    }
    $hasText = static function (mixed $value): bool { return is_string($value) && trim($value) !== ''; };
    $checked = [];
    foreach ($parts as $part) if ($hasText($part)) $checked[] = $part;
    return api_ai_result_text(implode('', $checked));
}
function api_ai_upstream(array $model, array $messages): string {
    if (!extension_loaded('curl')) throw new RuntimeException('AI cURL unavailable');
    $request = api_ai_provider_request($model, $messages); $host = (string)parse_url($request['url'], PHP_URL_HOST);
    $ip = api_ai_resolve_public($host); $key = api_ai_secret($model['secret_alias']);
    $headers = ['Content-Type: application/json', 'Accept: application/json'];
    if ($model['protocol'] === 'anthropic') { $headers[] = 'x-api-key: '.$key; $headers[] = 'anthropic-version: 2023-06-01'; }
    elseif ($model['protocol'] === 'gemini') $headers[] = 'x-goog-api-key: '.$key;
    else $headers[] = 'Authorization: Bearer '.$key;
    $payload = json_encode($request['body'], JSON_THROW_ON_ERROR | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    if (strlen($payload) > 24576) throw new RuntimeException('AI upstream request too large');
    $curl = curl_init($request['url']); if ($curl === false) throw new RuntimeException('AI transport unavailable');
    $response = ''; $overflow = false; $headerBytes = 0;
    try {
        $configured = curl_setopt_array($curl, [
            CURLOPT_POST => true, CURLOPT_POSTFIELDS => $payload, CURLOPT_HTTPHEADER => $headers,
            CURLOPT_PROTOCOLS => CURLPROTO_HTTPS, CURLOPT_REDIR_PROTOCOLS => CURLPROTO_HTTPS,
            CURLOPT_FOLLOWLOCATION => false, CURLOPT_MAXREDIRS => 0, CURLOPT_PROXY => '', CURLOPT_NETRC => CURL_NETRC_IGNORED,
            CURLOPT_SSL_VERIFYPEER => true, CURLOPT_SSL_VERIFYHOST => 2, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => AI_UPSTREAM_TIMEOUT_SECONDS,
            CURLOPT_RESOLVE => [$host.':443:'.(str_contains($ip, ':') ? '['.$ip.']' : $ip)],
            CURLOPT_USERAGENT => 'Xingchen-AI/1', CURLOPT_ENCODING => 'identity',
            CURLOPT_WRITEFUNCTION => static function ($handle, string $chunk) use (&$response, &$overflow): int {
                if (strlen($response) + strlen($chunk) > AI_MAX_RESPONSE_BYTES) { $overflow = true; return 0; }
                $response .= $chunk; return strlen($chunk);
            },
            CURLOPT_HEADERFUNCTION => static function ($handle, string $line) use (&$headerBytes): int { $headerBytes += strlen($line); return $headerBytes > 16384 ? 0 : strlen($line); },
        ]);
        if (!$configured) throw new RuntimeException('AI secure transport options unavailable');
        $ok = curl_exec($curl); $status = (int)curl_getinfo($curl, CURLINFO_RESPONSE_CODE); $type = (string)curl_getinfo($curl, CURLINFO_CONTENT_TYPE);
        if ($ok === false || $overflow || $status < 200 || $status >= 300 || !preg_match('~^(?:application/(?:[a-z0-9.+-]*\+)?json)(?:\s*;|$)~i', $type)) throw new RuntimeException('AI upstream failure');
        $root = json_decode($response, true, 48, JSON_THROW_ON_ERROR);
        if (!is_array($root) || array_is_list($root)) throw new RuntimeException('AI upstream JSON invalid');
        return api_ai_provider_text($model['protocol'], $root);
    } finally { curl_close($curl); unset($headers, $key, $payload, $response); }
}

/** Hook this before Api.php's generic admin/developer fallback. No keys are returned by any route. */
function api_ai_route(string $method, string $path): never {
    if ($method === 'GET' && $path === '/api/v1/ai/models') api_ok(api_ai_models());
    if ($method === 'GET' && $path === '/api/v1/ai/credits') api_ok(api_ai_credit_summary());
    if ($method === 'GET' && $path === '/api/v1/ai/credits/ledger') api_ok(api_ai_credit_history());
    if ($method === 'POST' && $path === '/api/v1/ai/checkin') api_ok(api_ai_checkin(api_body()));
    if ($method === 'POST' && $path === '/api/v1/ai/generate') api_ok(api_ai_generate(api_body()));
    if ($method === 'GET' && preg_match('~^/api/v1/ai/requests/([0-9a-f-]{36})$~iD', $path, $m)) api_ok(api_ai_request_status($m[1]));
    if ($method === 'GET' && in_array($path, ['/api/v1/admin/ai/models', '/api/v1/developer/ai/models'], true)) api_ok(api_ai_admin_models());
    if ($method === 'POST' && $path === '/api/v1/developer/ai/models') api_ok(api_ai_model_create(api_body()));
    if ($method === 'PATCH' && preg_match('~^/api/v1/(?:admin|developer)/ai/models/([0-9a-f-]{36})$~iD', $path, $m)) api_ok(api_ai_model_update($m[1], api_body()));
    if ($method === 'POST' && preg_match('~^/api/v1/developer/ai/models/([0-9a-f-]{36})/retire$~iD', $path, $m)) api_ok(api_ai_model_retire($m[1]));
    if ($method === 'GET' && in_array($path, ['/api/v1/admin/ai/settings', '/api/v1/developer/ai/settings'], true)) api_ok(api_ai_settings_admin());
    if ($method === 'PATCH' && $path === '/api/v1/developer/ai/settings') api_ok(api_ai_settings_update(api_body()));
    if ($method === 'GET' && preg_match('~^/api/v1/developer/ai/users/([0-9a-f-]{36})/credits$~iD', $path, $m)) api_ok(api_ai_user_credits($m[1]));
    if ($method === 'POST' && preg_match('~^/api/v1/developer/ai/users/([0-9a-f-]{36})/credits$~iD', $path, $m)) api_ok(api_ai_adjust_credits($m[1], api_body()));
    api_fail(404, 'not_found', 'AI 接口不存在');
}
