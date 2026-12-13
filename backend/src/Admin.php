<?php
declare(strict_types=1);

/** Audit fields are deliberately selected by callers: never pass OTPs, tokens, mail bodies or credentials. */
function api_audit_admin(array $actor, string $action, string $targetType, string $targetId, string $outcome = 'allowed', array $details = []): void {
    $q = api_db()->prepare('INSERT INTO admin_audit_events(actor_id,action,target_type,target_id,outcome,details,request_ip,device_id,created_at) VALUES(?,?,?,?,?,?,?,?,?)');
    $q->execute([$actor['id'], $action, $targetType, $targetId, $outcome, json_encode($details, JSON_THROW_ON_ERROR | JSON_UNESCAPED_UNICODE), api_ip(), api_device_id(), api_now()]);
}
/** Serializes privileged changes and re-reads the actor's session, role and bans after taking the lock. */
function api_privileged_action(string $action, string $targetType, string $targetId, callable $work): array {
    $actor = null;
    try {
        return api_transaction(function () use ($action, $targetType, $targetId, $work, &$actor) {
            api_lock('privileged-state');
            $actor = api_auth(true, false);
            api_require_not_banned((string)$actor['id'], (string)$actor['status']);
            api_require_role($actor, ['admin', 'developer']);
            $result = $work($actor);
            api_audit_admin($actor, $action, $targetType, (string)($result['audit_target'] ?? $targetId), 'allowed', $result['audit_details'] ?? []);
            return $result['response'] ?? [];
        });
    } catch (ApiProblem $error) {
        if ($actor !== null) api_audit_admin($actor, $action, $targetType, $targetId, 'denied', ['error' => $error->error]);
        throw $error;
    }
}
function api_target_user(string $id): array {
    $q = api_db()->prepare('SELECT id,role,status FROM users WHERE id=?'.api_for_update()); $q->execute([$id]); $target = $q->fetch(PDO::FETCH_ASSOC);
    if (!$target) api_fail(404, 'user_not_found', '用户不存在');
    return $target;
}
function api_ban_authorize(array $actor, array $target, string $type): void {
    api_require_role($actor, ['admin', 'developer']);
    if ($target['role'] === 'developer' || $target['id'] === $actor['id']) api_fail(403, 'protected_account', '不能封禁开发者账号或当前账号');
    if ($actor['role'] === 'admin' && ($type !== 'account' || $target['role'] !== 'user')) api_fail(403, 'forbidden', '管理员只能管理普通用户的账号封禁');
}
function api_create_ban(string $targetId, array $body): array {
    return api_privileged_action('ban_create', 'user', $targetId, function (array $actor) use ($targetId, $body) {
        $type = api_enum($body['type'] ?? 'account', ['account', 'ip', 'device'], 'invalid_ban_type');
        $target = api_target_user($targetId); api_ban_authorize($actor, $target, $type);
        $subject = $targetId;
        if ($type === 'ip') {
            $raw = api_text($body['value'] ?? null, 45, 'invalid_ip');
            $subject = api_canonical_ip($raw) ?? api_fail(400, 'invalid_ip', 'IP 地址无效');
        } elseif ($type === 'device') {
            $subject = strtolower(api_text($body['value'] ?? null, 36, 'invalid_device'));
            if (!preg_match('/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/D', $subject)) api_fail(400, 'invalid_device', '安装标识无效');
        }
        if (($type === 'ip' && $subject === api_ip()) || ($type === 'device' && $subject === api_device_id())) api_fail(403, 'self_block_forbidden', '不能封禁当前正在使用的网络或安装实例');
        $reason = api_text($body['reason'] ?? null, 500, 'invalid_reason'); $expires = api_datetime($body['expires_at'] ?? null, true);
        $db = api_db();
        $db->prepare('INSERT INTO bans(subject_type,subject_value,reason,created_by,created_by_role,created_at,expires_at) VALUES(?,?,?,?,?,?,?)')
            ->execute([$type, $subject, $reason, $actor['id'], $actor['role'], api_now(), $expires]);
        $id = (int)$db->lastInsertId();
        // Keep valid sessions: a banned token must produce 403, and automatically work after ban expiry.
        // Explicit session revocation and role changes remain separate 401-producing operations.
        return ['audit_target' => $targetId, 'audit_details' => ['ban_id' => $id, 'type' => $type, 'expires_at' => $expires], 'response' => ['ban_id' => $id]];
    });
}
function api_revoke_ban(string $banId): array {
    return api_privileged_action('ban_revoke', 'ban', $banId, function (array $actor) use ($banId) {
        $db = api_db(); $q = $db->prepare('SELECT id,subject_type,subject_value,created_by,created_by_role,revoked_at FROM bans WHERE id=?'.api_for_update()); $q->execute([$banId]); $ban = $q->fetch(PDO::FETCH_ASSOC);
        if (!$ban) api_fail(404, 'ban_not_found', '封禁记录不存在');
        if ($actor['role'] === 'admin') {
            if ($ban['subject_type'] !== 'account' || $ban['created_by_role'] !== 'admin') api_fail(403, 'forbidden', '此封禁仅可由开发者解除');
            $target = api_target_user((string)$ban['subject_value']);
            if ($target['role'] !== 'user') api_fail(403, 'forbidden', '管理员只能管理普通用户的账号封禁');
        }
        if ($ban['revoked_at'] === null) $db->prepare('UPDATE bans SET revoked_at=? WHERE id=?')->execute([api_now(), $banId]);
        return ['audit_details' => ['type' => $ban['subject_type']]];
    });
}
function api_change_role(string $targetId, array $body): array {
    return api_privileged_action('role_update', 'user', $targetId, function (array $actor) use ($targetId, $body) {
        api_require_role($actor, ['developer']);
        $role = api_enum($body['role'] ?? null, ['user', 'admin'], 'invalid_role'); $target = api_target_user($targetId);
        if ($target['role'] === 'developer') api_fail(403, 'protected_account', '不能修改开发者角色');
        api_db()->prepare('UPDATE users SET role=? WHERE id=?')->execute([$role, $targetId]);
        if ($role !== $target['role']) api_db()->prepare('DELETE FROM sessions WHERE user_id=?')->execute([$targetId]);
        return ['audit_details' => ['from' => $target['role'], 'to' => $role]];
    });
}
function api_notice_create(array $body): array {
    return api_privileged_action('notice_create', 'notice', 'new', function (array $actor) use ($body) {
        $title = api_text($body['title'] ?? null, 160, 'invalid_notice'); $text = api_text($body['body'] ?? null, 10000, 'invalid_notice');
        $status = api_enum($body['status'] ?? 'draft', ['draft', 'published'], 'invalid_status');
        if (isset($body['pinned']) && !is_bool($body['pinned'])) api_fail(400, 'invalid_notice', '置顶选项无效');
        $starts = api_datetime($body['starts_at'] ?? null); $ends = api_datetime($body['ends_at'] ?? null);
        if ($ends !== null && $starts !== null && $ends <= $starts) api_fail(400, 'invalid_date', '结束时间必须晚于开始时间');
        $db = api_db(); $now = api_now();
        $db->prepare('INSERT INTO announcements(title,body,status,pinned,starts_at,ends_at,created_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)')
            ->execute([$title, $text, $status, ($body['pinned'] ?? false) ? 1 : 0, $starts, $ends, $actor['id'], $now, $now]);
        $id = (int)$db->lastInsertId();
        return ['audit_target' => (string)$id, 'audit_details' => ['status' => $status], 'response' => ['id' => $id]];
    });
}
function api_notice_status(string $id, array $body): array {
    return api_privileged_action('notice_update', 'notice', $id, function (array $actor) use ($id, $body) {
        $status = api_enum($body['status'] ?? null, ['draft', 'published', 'archived'], 'invalid_status');
        $q = api_db()->prepare('SELECT status FROM announcements WHERE id=?'.api_for_update()); $q->execute([$id]); $old = $q->fetchColumn();
        if ($old === false) api_fail(404, 'notice_not_found', '公告不存在');
        api_db()->prepare('UPDATE announcements SET status=?,updated_at=? WHERE id=?')->execute([$status, api_now(), $id]);
        return ['audit_details' => ['from' => $old, 'to' => $status]];
    });
}
function api_feedback_update(string $id, array $body): array {
    return api_privileged_action('feedback_update', 'feedback', $id, function (array $actor) use ($id, $body) {
        $status = api_enum($body['status'] ?? 'reviewing', ['new', 'reviewing', 'replied', 'closed'], 'invalid_status');
        $reply = isset($body['reply']) ? api_text($body['reply'], 4000, 'invalid_reply', true) : null;
        $q = api_db()->prepare('SELECT status FROM feedback WHERE id=?'.api_for_update()); $q->execute([$id]); $old = $q->fetchColumn();
        if ($old === false) api_fail(404, 'feedback_not_found', '反馈不存在');
        api_db()->prepare('UPDATE feedback SET status=?,admin_reply=?,handled_by=?,updated_at=? WHERE id=?')->execute([$status, $reply, $actor['id'], api_now(), $id]);
        return ['audit_details' => ['from' => $old, 'to' => $status, 'has_reply' => $reply !== null && $reply !== '']];
    });
}
function api_settings_update(array $body): array {
    return api_privileged_action('setting_update', 'setting', 'registration_enabled', function (array $actor) use ($body) {
        api_require_role($actor, ['developer']);
        if (!is_bool($body['registration_enabled'] ?? null)) api_fail(400, 'invalid_setting', '注册开关无效');
        $sql = 'INSERT INTO app_settings(setting_key,setting_value,updated_by,updated_at) VALUES(?,?,?,?)';
        $sql .= api_mysql() ? ' ON DUPLICATE KEY UPDATE setting_value=VALUES(setting_value),updated_by=VALUES(updated_by),updated_at=VALUES(updated_at)'
            : ' ON CONFLICT(setting_key) DO UPDATE SET setting_value=excluded.setting_value,updated_by=excluded.updated_by,updated_at=excluded.updated_at';
        api_db()->prepare($sql)->execute(['registration_enabled', $body['registration_enabled'] ? 'true' : 'false', $actor['id'], api_now()]);
        return ['audit_details' => ['enabled' => $body['registration_enabled']]];
    });
}
function api_admin_route(string $method, string $path): never {
    // Writes are authorized inside their transaction, not by a stale pre-transaction role check.
    if ($method === 'POST' && $path === '/api/v1/admin/notices') api_ok(api_notice_create(api_body()));
    if ($method === 'PATCH' && preg_match('~^/api/v1/admin/notices/(\d+)$~D', $path, $m)) api_ok(api_notice_status($m[1], api_body()));
    if ($method === 'PATCH' && preg_match('~^/api/v1/admin/feedback/(\d+)$~D', $path, $m)) api_ok(api_feedback_update($m[1], api_body()));
    if ($method === 'PATCH' && preg_match('~^/api/v1/admin/users/([0-9a-f-]{36})/role$~iD', $path, $m)) api_ok(api_change_role(strtolower($m[1]), api_body()));
    if ($method === 'POST' && preg_match('~^/api/v1/admin/users/([0-9a-f-]{36})/ban$~iD', $path, $m)) api_ok(api_create_ban(strtolower($m[1]), api_body()));
    if ($method === 'POST' && preg_match('~^/api/v1/admin/bans/(\d+)/revoke$~D', $path, $m)) api_ok(api_revoke_ban($m[1]));
    if ($method === 'PATCH' && $path === '/api/v1/developer/settings') api_ok(api_settings_update(api_body()));
    $user = api_auth(); api_require_role($user, ['admin', 'developer']); $db = api_db();
    if ($method === 'GET' && $path === '/api/v1/admin/users') {
        $q = $db->query($user['role'] === 'developer'
            ? 'SELECT id,email,role,status,created_at,last_login_at FROM users ORDER BY created_at DESC LIMIT 500'
            : "SELECT id,email,role,status,created_at,last_login_at FROM users WHERE role='user' ORDER BY created_at DESC LIMIT 500");
        api_ok(['users' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/admin/feedback') {
        $q = $db->query('SELECT f.id,f.category,f.message,f.app_version,f.status,f.admin_reply,f.created_at,u.email FROM feedback f JOIN users u ON u.id=f.user_id ORDER BY f.created_at DESC LIMIT 300'); api_ok(['feedback' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/admin/notices') {
        $q = $db->query('SELECT id,title,body,status,pinned,starts_at,ends_at,updated_at FROM announcements ORDER BY updated_at DESC LIMIT 300'); api_ok(['announcements' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/admin/stats') {
        $q = $db->prepare('SELECT stat_date,event_name,app_version,event_count FROM daily_stats WHERE stat_date>=? ORDER BY stat_date DESC,event_name,app_version'); $q->execute([gmdate('Y-m-d', time() - 90 * 86400)]); api_ok(['stats' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/admin/bans') {
        $q = $db->query($user['role'] === 'developer'
            ? 'SELECT id,subject_type,subject_value,reason,created_by,created_by_role,created_at,expires_at,revoked_at FROM bans ORDER BY created_at DESC LIMIT 500'
            : "SELECT b.id,b.subject_type,b.subject_value,b.reason,b.created_by,b.created_by_role,b.created_at,b.expires_at,b.revoked_at FROM bans b JOIN users u ON u.id=b.subject_value WHERE b.subject_type='account' AND b.created_by_role='admin' AND u.role='user' ORDER BY b.created_at DESC LIMIT 500");
        api_ok(['bans' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/admin/risk-events') {
        api_require_role($user, ['developer']);
        $q = $db->prepare('SELECT id,user_id,email_hash,action,outcome,request_ip,device_id,user_agent,app_version,android_api,created_at FROM auth_events WHERE created_at>=? ORDER BY created_at DESC LIMIT 500'); $q->execute([api_after(-30 * 86400)]); api_ok(['events' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/developer/audit-events') {
        api_require_role($user, ['developer']);
        $q = $db->query('SELECT id,actor_id,action,target_type,target_id,outcome,details,request_ip,device_id,created_at FROM admin_audit_events ORDER BY id DESC LIMIT 500'); api_ok(['events' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'GET' && $path === '/api/v1/developer/settings') {
        api_require_role($user, ['developer']); api_ok(['registration_enabled' => api_dynamic_setting('registration_enabled', (bool)(api_config()['registration_enabled'] ?? false))]);
    }
    api_fail(404, 'not_found', '管理接口不存在');
}
