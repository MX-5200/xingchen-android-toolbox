<?php
declare(strict_types=1);
require_once __DIR__.'/Core.php';
require_once __DIR__.'/Mail.php';
require_once __DIR__.'/Auth.php';
require_once __DIR__.'/Admin.php';
require_once __DIR__.'/Ai.php';

function api_route(string $method, string $path): never {
    if ($method === 'GET' && $path === '/api/v1/health') api_ok(['service' => 'xingchen-api', 'version' => '1']);
    if ($method === 'GET' && $path === '/api/v1/privacy') api_ok([
        'version' => api_config()['privacy_version'],
        'items' => [
            '为防滥用和处理封禁，服务端记录登录/验证码请求的来源 IP、应用生成的安装标识、请求 User-Agent、应用版本及 Android API 级别。',
            '不读取 IMEI、序列号、广告 ID、精确位置、通讯录或文件内容。',
            '登录风险和后台操作审计保留最多 '.api_retention_days().' 天，需服务器定期执行清理任务；验证码使用后即删除，聚合统计不保存逐条用户事件。',
            '使用默认 AI 服务时，你提交的提示词及本次发送的对话上下文会经本服务发送给所选模型的上游服务商，由该服务商按其政策处理；本服务不保存 AI 对话原文或生成结果，保留请求指纹和积分对账记录。',
            '离线工具不要求登录；账号、网络或安装实例被限制时，仅阻止联网功能，不关闭本机离线工具。',
        ],
        'contact' => 'https://github.com/MX-5200/xingchen-android-toolbox/issues',
    ]);
    if ($method === 'GET' && $path === '/api/v1/notices') {
        $q = api_db()->prepare("SELECT id,title,body,pinned,updated_at FROM announcements WHERE status='published' AND (starts_at IS NULL OR starts_at<=?) AND (ends_at IS NULL OR ends_at>?) ORDER BY pinned DESC,updated_at DESC LIMIT 30");
        $q->execute([api_now(), api_now()]); $notices = $q->fetchAll(PDO::FETCH_ASSOC);
        foreach ($notices as &$notice) { $notice['id'] = (int)$notice['id']; $notice['pinned'] = (bool)$notice['pinned']; } unset($notice);
        api_ok(['announcements' => $notices]);
    }
    if ($method === 'POST' && $path === '/api/v1/auth/code/register') api_ok(api_send_code(api_body(), 'register'));
    if ($method === 'POST' && $path === '/api/v1/auth/code/login') api_ok(api_send_code(api_body(), 'login'));
    if ($method === 'POST' && $path === '/api/v1/auth/register') api_ok(api_complete_auth(api_body(), 'register'));
    if ($method === 'POST' && $path === '/api/v1/auth/login') api_ok(api_complete_auth(api_body(), 'login'));
    if ($method === 'GET' && $path === '/api/v1/auth/me') { $user = api_auth(); api_ok(['user' => api_public_user($user)]); }
    if ($method === 'POST' && $path === '/api/v1/auth/logout') {
        $user = api_auth(true, false);
        api_db()->prepare('DELETE FROM sessions WHERE token_hash=?')->execute([hash('sha256', $user['token'])]); api_ok();
    }
    if ($method === 'POST' && $path === '/api/v1/feedback') {
        $user = api_auth(); $body = api_body(); $category = api_enum($body['category'] ?? 'other', ['bug', 'suggestion', 'other'], 'invalid_category');
        $message = api_text($body['message'] ?? null, 4000, 'invalid_message');
        $id = api_transaction(function () use ($user, $category, $message) {
            api_rate_consume([['feedback:account:'.$user['id'], 10, 3600]]);
            $q = api_db()->prepare("INSERT INTO feedback(user_id,category,message,app_version,status,created_at,updated_at) VALUES(?,?,?,?,'new',?,?)");
            $q->execute([$user['id'], $category, $message, api_app_version(), api_now(), api_now()]); return (int)api_db()->lastInsertId();
        });
        api_ok(['id' => $id]);
    }
    if ($method === 'GET' && $path === '/api/v1/feedback') {
        $user = api_auth(); $q = api_db()->prepare('SELECT id,category,message,app_version,status,admin_reply,created_at,updated_at FROM feedback WHERE user_id=? ORDER BY id DESC LIMIT 100');
        $q->execute([$user['id']]); api_ok(['feedback' => $q->fetchAll(PDO::FETCH_ASSOC)]);
    }
    if ($method === 'POST' && $path === '/api/v1/events') {
        $user = api_auth(); $body = api_body();
        $event = api_enum($body['event'] ?? null, ['app_open', 'notice_open', 'notice_dismiss', 'feature_open', 'feedback_submit'], 'invalid_event');
        api_transaction(function () use ($user, $event) {
            api_rate_consume([['events:account:'.$user['id'], 240, 3600]]);
            $sql = 'INSERT INTO daily_stats(stat_date,event_name,app_version,event_count) VALUES(?,?,?,1)';
            $sql .= api_mysql() ? ' ON DUPLICATE KEY UPDATE event_count=event_count+1'
                : ' ON CONFLICT(stat_date,event_name,app_version) DO UPDATE SET event_count=event_count+1';
            api_db()->prepare($sql)->execute([gmdate('Y-m-d'), $event, api_app_version() ?: 'unknown']);
        }); api_ok();
    }
    if (str_starts_with($path, '/api/v1/ai/') || str_starts_with($path, '/api/v1/admin/ai/') || str_starts_with($path, '/api/v1/developer/ai/')) api_ai_route($method, $path);
    if (str_starts_with($path, '/api/v1/admin/') || str_starts_with($path, '/api/v1/developer/')) api_admin_route($method, $path);
    api_fail(404, 'not_found', '接口不存在');
}
function api_boot(): void {
    global $CONFIG, $DB;
    ini_set('display_errors', '0');
    header('X-Content-Type-Options: nosniff'); header('Referrer-Policy: no-referrer'); header('X-Frame-Options: DENY'); header('Cache-Control: no-store');
    $bootStage = 'configuration';
    try {
        $configFile = dirname(__DIR__).'/config.php';
        if (!is_file($configFile)) api_fail(503, 'not_configured', '后端尚未配置');
        $CONFIG = require $configFile;
        if (!is_array($CONFIG) || !isset($CONFIG['db']['dsn'], $CONFIG['db']['user'], $CONFIG['db']['password'], $CONFIG['privacy_version'])
            || !is_string($CONFIG['db']['dsn']) || !str_starts_with($CONFIG['db']['dsn'], 'mysql:')) api_fail(503, 'invalid_configuration', '后端配置无效');
        $origin = (string)($_SERVER['HTTP_ORIGIN'] ?? '');
        if ($origin !== '') {
            if (!in_array($origin, $CONFIG['allowed_origins'] ?? [], true)) api_fail(403, 'origin_denied', '请求来源不允许');
            header('Access-Control-Allow-Origin: '.$origin); header('Vary: Origin');
            header('Access-Control-Allow-Headers: Content-Type, Authorization, X-Xingchen-Device, X-Xingchen-App-Version, X-Xingchen-Android-API');
            header('Access-Control-Allow-Methods: GET, POST, PATCH, OPTIONS');
        }
        if (($_SERVER['REQUEST_METHOD'] ?? '') === 'OPTIONS') { http_response_code(204); exit; }
        $bootStage = 'database_connect';
        $DB = new PDO($CONFIG['db']['dsn'], $CONFIG['db']['user'], $CONFIG['db']['password'], [
            PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC, PDO::ATTR_EMULATE_PREPARES => false,
        ]);
        $bootStage = 'database_timezone';
        $DB->exec("SET time_zone = '+00:00'");
        $bootStage = 'routing';
        $method = (string)($_SERVER['REQUEST_METHOD'] ?? 'GET');
        $path = parse_url((string)($_SERVER['REQUEST_URI'] ?? '/'), PHP_URL_PATH) ?: '/';
        api_route($method, $path);
    } catch (ApiProblem $error) {
        api_json($error->status, ['ok' => false, 'error' => $error->error, 'message' => $error->getMessage()]);
    } catch (JsonException $error) {
        api_json(400, ['ok' => false, 'error' => 'invalid_json', 'message' => '请求 JSON 格式无效']);
    } catch (Throwable $error) {
        // Exception messages may include SQL, paths or credentials. Log the class only.
        $safeCode = preg_match('/^[A-Za-z0-9]{1,10}$/D', (string)$error->getCode()) ? (string)$error->getCode() : 'unknown';
        error_log('xingchen-api stage='.$bootStage.' class='.get_class($error).' code='.$safeCode);
        api_json(503, ['ok' => false, 'error' => 'server_error', 'message' => '服务暂时不可用，请稍后重试']);
    }
}
